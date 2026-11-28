<?php

declare(strict_types=1);

namespace Jonesmod\Controllers;

use Jonesmod\Database\Queries;
use Jonesmod\Http\ApiError;
use Jonesmod\Http\Request;

final readonly class DungeonRoomController
{
    private const START_TOLERANCE = 8;

    public function __construct(private Queries $db)
    {
    }

    public function sync(): array
    {
        $body = Request::json();
        $updates = self::validateUpdates($body['rooms'] ?? null);
        $now = time();
        $scope = array_key_exists('instance', $body)
            ? $this->matchRun($body['instance'], $body['elapsed'] ?? null, $now)
            : Request::hex($body['scope'] ?? null, 64);
        if ($scope === null) {
            return ['rooms' => []];
        }
        if ($updates !== []) {
            $values = implode(', ', array_fill(0, count($updates), '(?, ?, ?, ?, ?)'));
            $params = [];
            foreach ($updates as $cell => [$found, $total]) {
                array_push($params, $scope, $cell, $found, $total, $now + 1800);
            }
            $this->db->run(
                "INSERT INTO dungeon_rooms (run_hash, cell, found, total, expires_at) VALUES $values
                 ON DUPLICATE KEY UPDATE
                     found = IF(expires_at <= ? OR total <> VALUES(total), VALUES(found), GREATEST(found, VALUES(found))),
                     total = VALUES(total), expires_at = VALUES(expires_at)",
                [...$params, $now],
            );
        }

        $rows = $this->db->run(
            'SELECT cell, found, total FROM dungeon_rooms WHERE run_hash = ? AND expires_at > ? ORDER BY cell',
            [$scope, $now],
        )->fetchAll(\PDO::FETCH_ASSOC);

        return ['rooms' => array_map(
            static fn (array $row): array => ['cell' => (int) $row['cell'], 'found' => (int) $row['found'],
                'total' => (int) $row['total']],
            $rows,
        )];
    }

    private function matchRun(mixed $instance, mixed $elapsed, int $now): ?string
    {
        $instance = Request::hex($instance, 64);
        if (!is_int($elapsed) || $elapsed < 0 || $elapsed > 14400) {
            throw new ApiError(400, 'invalid_dungeon_elapsed');
        }
        $started = $now - $elapsed;
        $newRun = 'expires_at <= ? OR VALUES(started_at) > started_at + ' . self::START_TOLERANCE;
        $this->db->run(
            "INSERT INTO dungeon_runs (instance_hash, run_hash, started_at, expires_at) VALUES (?, ?, ?, ?)
             ON DUPLICATE KEY UPDATE
                 run_hash = IF($newRun, VALUES(run_hash), run_hash),
                 started_at = IF($newRun, VALUES(started_at), started_at),
                 expires_at = IF(ABS(CAST(started_at AS SIGNED) - ?) <= ?, VALUES(expires_at), expires_at)",
            [$instance, bin2hex(random_bytes(32)), $started, $now + 1800,
                $now, $now, $started, self::START_TOLERANCE],
        );
        $row = $this->db->run(
            'SELECT run_hash, started_at FROM dungeon_runs WHERE instance_hash = ?',
            [$instance],
        )->fetch(\PDO::FETCH_ASSOC);
        return $row !== false && abs($started - (int) $row['started_at']) <= self::START_TOLERANCE
            ? $row['run_hash'] : null;
    }

    private static function validateUpdates(mixed $rooms): array
    {
        if (!is_array($rooms) || !array_is_list($rooms) || count($rooms) > 36) {
            throw new ApiError(400, 'invalid_dungeon_rooms');
        }
        $updates = [];
        foreach ($rooms as $room) {
            $cell = $room['cell'] ?? null;
            $found = $room['found'] ?? null;
            $total = $room['total'] ?? null;
            if (!is_int($cell) || $cell < 0 || $cell >= 36 || isset($updates[$cell])
                || !is_int($found) || !is_int($total) || $found < 0 || $found > $total || $total > 999) {
                throw new ApiError(400, 'invalid_dungeon_room');
            }
            $updates[$cell] = [$found, $total];
        }
        ksort($updates);
        return $updates;
    }
}
