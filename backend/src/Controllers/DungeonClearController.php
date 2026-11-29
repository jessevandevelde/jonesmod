<?php

declare(strict_types=1);

namespace Jonesmod\Controllers;

use Jonesmod\Database\Queries;
use Jonesmod\Http\ApiError;
use Jonesmod\Http\Request;
use Jonesmod\Models\AuthenticatedPlayer;
use Jonesmod\Services\DungeonClearPlanner;
use Jonesmod\Services\DungeonClearState;

final readonly class DungeonClearController
{
    public function __construct(private Queries $db)
    {
    }

    public function sync(AuthenticatedPlayer $player): array
    {
        $body = Request::json();
        if ($body === ['check' => true]) {
            try {
                $this->db->run('SELECT 1 FROM dungeon_clear_sessions LIMIT 1');
                $this->db->run('SELECT 1 FROM dungeon_runs LIMIT 1');
            } catch (\PDOException $error) {
                if ($error->getCode() === '42S02') {
                    return ['ready' => false, 'message' => 'Import dungeon_clear.sql and ensure dungeon_runs exists.'];
                }
                throw $error;
            }
            return ['ready' => true, 'message' => 'Clear priority endpoint and database tables are ready.'];
        }
        $update = self::observation($body);
        $debug = ($body['debug'] ?? false) === true;
        $id = hash('sha256', $player->uuid);
        $now = time();
        if ($update['soloTesting'] && !$update['history']) {
            $session = [];
            if (isset($body['branch'])) {
                $branch = self::branch($body['branch']);
                $session['plan']['assignments'][$id] = ['state' => 'SPLIT_EXPLORATION',
                    'cell' => $branch['target'], 'branch' => $branch];
            }
            $session = (new DungeonClearState())->update($session, $id, $update, $now);
            return $this->result($session, $id, $debug);
        }
        $scope = (new DungeonRoomController($this->db))->matchRun($body['instance'] ?? null, $body['elapsed'] ?? null, $now);
        if ($scope === null) {
            throw new ApiError(409, 'dungeon_run_mismatch');
        }

        $response = $this->db->transaction(function () use ($scope, $id, $now, $update, $debug): array {
            $this->db->run('INSERT IGNORE INTO dungeon_clear_sessions (run_hash, payload, expires_at) VALUES (?, ?, ?)',
                [$scope, '{}', $now + 1800]);
            $row = $this->db->run('SELECT payload FROM dungeon_clear_sessions WHERE run_hash = ? FOR UPDATE',
                [$scope])->fetchColumn();
            $session = json_decode($row, true, 32, JSON_THROW_ON_ERROR);
            $recorded = $session['recorded'] ?? false;
            $session = (new DungeonClearState())->update($session, $id, $update, $now);
            $this->db->run('UPDATE dungeon_clear_sessions SET payload = ?, expires_at = ? WHERE run_hash = ?',
                [json_encode($session, JSON_THROW_ON_ERROR), $now + 1800, $scope]);
            if (!$recorded && $session['recorded']) {
                $durations = [];
                foreach ($session['timings'] as $cell => $timing) {
                    if (isset($timing['clear']) && $timing['clear'] > $timing['seen']) {
                        $durations[$cell] = $timing['clear'] - $timing['seen'];
                    }
                }
                $this->db->run('INSERT IGNORE INTO dungeon_clear_history VALUES (?, ?, ?)', [$scope,
                    json_encode(['floor' => 'M7', 'geometry' => $session['geometry'], 'rooms' => $session['rooms'],
                        'secondsFromDiscovery' => $durations, 'predictions' => $session['observedPredictions'] ?? []],
                        JSON_THROW_ON_ERROR), $now]);
            }
            $result = $this->result($session, $id, $debug);
            if ($debug) {
                $result['debug']['historicalLayouts'] = (int) $this->db->run('SELECT COUNT(*) FROM dungeon_clear_history')
                    ->fetchColumn();
            }
            return $result;
        });
        if (random_int(1, 64) === 1) {
            $this->db->run('DELETE FROM dungeon_clear_sessions WHERE expires_at <= ? LIMIT 100', [$now]);
        }
        return $response;
    }

    private function result(array $session, string $id, bool $debug): array
    {
        $plan = $session['plan'];
        $otherCells = [];
        $assignedClasses = [];
        foreach ($plan['assignments'] as $other => $assignment) {
            if ($other !== $id && $assignment['cell'] !== null && isset($assignment['key'])) {
                $otherCells[] = $assignment['cell'];
            }
            if (isset($assignment['key'])) {
                $assignedClasses[$assignment['key']] = $plan['debug']['players'][$other]['class'];
            }
        }
        $splits = $session['predictions']['splits'];
        foreach ($splits as &$split) {
            $class = $assignedClasses['split:' . $split['cell']] ?? null;
            if ($class !== null) {
                $split['assignedClass'] = $class;
            }
        }
        unset($split);
        return ['version' => $session['version'], 'stage' => $plan['stage'], 'splits' => $splits,
            'confirmed' => $plan['confirmed'], 'specials' => $session['predictions']['specials'],
            'objective' => $plan['assignments'][$id] ?? null, 'teammates' => array_values(array_unique($otherCells)),
            'urgent' => $plan['urgent']] + ($debug ? ['debug' => $plan['debug'] + [
                'geometryVersion' => $session['geometryVersion'], 'recalculated' => $session['recalculated'],
            ]] : []);
    }

    public static function observation(array $body): array
    {
        $map = $body['geometry'] ?? null;
        $player = $body['player'] ?? null;
        $rooms = $body['rooms'] ?? null;
        $party = $body['party'] ?? [];
        $floor = $body['floor'] ?? null;
        $soloTesting = ($body['soloTesting'] ?? false) === true && $party === [];
        if (($floor !== 'M7' && !($floor === 'F7' && $soloTesting))
            || !is_array($map) || !is_array($player) || !is_array($rooms)
            || !array_is_list($rooms) || count($rooms) > 36 || !is_array($party) || !array_is_list($party)
            || count($party) > 4 || !is_int($body['sequence'] ?? null) || $body['sequence'] < 0) {
            throw new ApiError(400, 'invalid_dungeon_clear_observation');
        }
        $geometry = [
            'revealed' => Request::hex($map['revealed'] ?? null, 9),
            'unexplored' => Request::hex($map['unexplored'] ?? null, 9),
            'doors' => Request::hex($map['doors'] ?? null, 15),
            'witherDoors' => Request::hex($map['witherDoors'] ?? '000000000000000', 15),
            'blood' => Request::hex($map['blood'] ?? null, 9),
        ];
        $geometry['entrance'] = self::cell($map['entrance'] ?? null);
        $seen = (int) hexdec($geometry['revealed']);
        if ($geometry['entrance'] !== null && ($seen & (1 << $geometry['entrance'])) === 0) {
            throw new ApiError(400, 'invalid_dungeon_entrance');
        }
        $observedRooms = [];
        foreach ($rooms as $room) {
            if (!is_array($room) || !in_array($room['type'] ?? null, DungeonClearPlanner::ROOM_TYPES, true)) {
                throw new ApiError(400, 'invalid_dungeon_clear_room');
            }
            $cell = self::cell($room['cell'] ?? null);
            $group = self::cell($room['group'] ?? $cell);
            $counts = [$room['found'] ?? null, $room['total'] ?? null];
            if ($cell === null || ($seen & (1 << $cell)) === 0 || ($seen & (1 << $group)) === 0
                || ($counts[1] !== null && (!is_int($counts[1]) || $counts[1] < 0 || $counts[1] > 999))
                || ($counts[0] !== null && (!is_int($counts[0]) || $counts[1] === null
                    || $counts[0] < 0 || $counts[0] > $counts[1]))) {
                throw new ApiError(400, 'invalid_dungeon_clear_room');
            }
            $name = $room['name'] ?? '';
            $observedRooms[$cell] = ['type' => $room['type'], 'group' => $group,
                'name' => is_string($name) && strlen($name) <= 80 ? $name : '',
                'clear' => ($room['clear'] ?? false) === true, 'complete' => ($room['complete'] ?? false) === true,
                'found' => $counts[0], 'total' => $counts[1]];
        }
        $teammates = [];
        foreach ($party as $member) {
            if (!is_array($member)) {
                throw new ApiError(400, 'invalid_dungeon_clear_player');
            }
            $teammates[hash('sha256', Request::hex($member['id'] ?? null, 32))] = self::player($member, false);
        }
        return ['geometry' => $geometry, 'rooms' => $observedRooms, 'player' => self::player($player, true),
            'party' => $teammates, 'bloodOpen' => ($body['bloodOpen'] ?? false) === true,
            'soloTesting' => $soloTesting, 'sequence' => $body['sequence'],
            'history' => $floor === 'M7' && ($body['history'] ?? false) === true,
            'finished' => ($body['finished'] ?? false) === true];
    }

    private static function branch(mixed $value): array
    {
        if (!is_array($value)) {
            throw new ApiError(400, 'invalid_dungeon_branch');
        }
        $entry = self::cell($value['entry'] ?? null);
        $target = self::cell($value['target'] ?? null);
        $members = $value['members'] ?? null;
        $outside = $value['outside'] ?? null;
        if ($entry === null || $target === null || !is_int($members) || !is_int($outside)
            || $members < 1 || $members >= (1 << 36) || $outside < 0 || $outside >= (1 << 36)
            || ($members & $outside) !== 0 || ($members & (1 << $entry)) === 0 || ($members & (1 << $target)) === 0) {
            throw new ApiError(400, 'invalid_dungeon_branch');
        }
        return compact('entry', 'target', 'members', 'outside');
    }

    private static function player(array $player, bool $mod): array
    {
        $class = $player['class'] ?? null;
        if (!in_array($class, DungeonClearPlanner::CLASSES, true)) {
            throw new ApiError(400, 'invalid_dungeon_clear_player');
        }
        return ['class' => $class, 'cell' => self::cell($player['cell'] ?? null), 'mod' => $mod,
            'firstRoom' => self::cell($player['firstRoom'] ?? null), 'working' => ($player['working'] ?? false) === true];
    }

    private static function cell(mixed $value): ?int
    {
        if ($value !== null && (!is_int($value) || $value < 0 || $value >= 36)) {
            throw new ApiError(400, 'invalid_dungeon_cell');
        }
        return $value;
    }
}
