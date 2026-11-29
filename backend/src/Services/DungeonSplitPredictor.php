<?php

declare(strict_types=1);

namespace Jonesmod\Services;

use Jonesmod\Http\ApiError;
use Jonesmod\Http\Request;
use RuntimeException;

final class DungeonSplitPredictor
{
    private const LARGE_BRANCH = 4;
    private const MIN_SAMPLES = 5;
    private const TARGET_SAMPLES = 12;

    public function predict(array $body): array
    {
        $revealed = (int) hexdec(Request::hex($body['revealed'] ?? null, 9));
        $doors = (int) hexdec(Request::hex($body['doors'] ?? null, 15));
        $unexplored = (int) hexdec(Request::hex($body['unexplored'] ?? '000000000', 9));
        $blood = (int) hexdec(Request::hex($body['blood'] ?? '000000000', 9));
        $terminals = (int) hexdec(Request::hex($body['terminals'] ?? '000000000', 9));
        $types = $body['types'] ?? str_repeat('.', 36);
        if (!is_string($types) || !preg_match('/^[.1-6s]{36}$/D', $types)) {
            throw new ApiError(400, 'invalid_dungeon_type_hints');
        }
        $entrance = $body['entrance'] ?? null;
        if ($entrance !== null && (!is_int($entrance) || $entrance < 0 || $entrance >= 36
            || ($revealed & (1 << $entrance)) === 0)) {
            throw new ApiError(400, 'invalid_dungeon_entrance');
        }
        if (($unexplored & $revealed) !== 0) {
            throw new ApiError(400, 'invalid_dungeon_unexplored');
        }

        $links = array_fill(0, 36, []);
        $observed = [];
        $exits = [];
        foreach (self::edges() as $edge => [$a, $b]) {
            $bit = 1 << $edge;
            $links[$a][] = [$b, $bit];
            $links[$b][] = [$a, $bit];
            if (($doors & $bit) === 0) {
                continue;
            }
            $seenA = ($revealed & (1 << $a)) !== 0;
            $seenB = ($revealed & (1 << $b)) !== 0;
            if (!$seenA && !$seenB) {
                throw new ApiError(400, 'invalid_dungeon_door');
            }
            $observed[$edge] = [$a, $b, $bit];
            if ($seenA !== $seenB && ($terminals & (1 << ($seenA ? $a : $b))) === 0) {
                $exits[$edge] = $seenA ? $b : $a;
            }
        }
        $exits = array_filter($exits, static fn (int $cell): bool => (($blood | $terminals) & (1 << $cell)) === 0);
        $frontier = array_flip($exits);
        if ($frontier === []) {
            return ['splits' => [], 'specials' => []];
        }

        $blocked = $revealed | $blood;
        [$capacity, $regions] = self::unexploredCapacity($blocked, $links);
        $sampled = $entrance === null || $exits === [] ? []
            : self::sampleExits($entrance, $blocked, $observed, $exits, $links, $types);
        $splits = [];
        $specials = [];
        ksort($frontier);
        foreach ($frontier as $cell => $edge) {
            if ($capacity[$cell] === 1) {
                $specials[] = $cell;
                continue;
            }
            if (isset($sampled[$cell])) {
                $split = $sampled[$cell];
            } elseif ($capacity[$cell] >= self::LARGE_BRANCH) {
                $split = ['cell' => $cell, 'edge' => $edge, 'basis' => 'space',
                    'expectedRooms' => min(7, (int) ceil($capacity[$cell] / 3))];
            } else {
                continue;
            }
            $origin = $observed[$edge][0] === $cell ? $observed[$edge][1] : $observed[$edge][0];
            $splits[] = $split + ['origin' => $origin, 'area' => $capacity[$cell], 'region' => $regions[$cell],
                'branching' => count($links[$cell]) - 1,
                'confidence' => $split['basis'] === 'samples' ? min(0.8, 0.5 + 0.01 * $split['samples']) : 0.3,
                'possibleTypes' => array_values(array_filter(['standard', 'puzzle', 'trap', 'miniboss'],
                    static fn (string $name): bool => match ($name) {
                        'puzzle' => substr_count($types, '4') < 5,
                        'trap' => !str_contains($types, '5'),
                        'miniboss' => !str_contains($types, '6'),
                        default => true,
                    })),
                'reason' => $split['basis'] === 'samples' ? 'Similar visible layouts have a branch here.'
                    : 'The visible grid leaves room for a branch.'];
        }
        return ['splits' => $splits, 'specials' => $specials];
    }

    private static function sampleExits(int $entrance, int $revealed, array $observed, array $exits, array $links,
        string $types): array
    {
        // Compare only layouts with the same entrance. Keep the closest door matches for each exit.
        $matches = [];
        $hints = array_filter(str_split($types), static fn (string $type): bool => $type !== '.');
        foreach (self::samples() as $sample) {
            if ($sample[$entrance] !== '1') {
                continue;
            }
            $connections = (int) hexdec(substr($sample, 36));
            $matching = [];
            foreach ($observed as $edge => [$a, $b, $bit]) {
                if (($connections & $bit) !== 0
                    && ($sample[$a] !== $sample[$b] || str_contains('123456', $sample[$a]))) {
                    $matching[$edge] = true;
                }
            }
            $score = count($matching);
            foreach ($hints as $cell => $type) {
                if ($type === $sample[$cell] || ($type === 's' && !str_contains('123456', $sample[$cell]))) {
                    $score++;
                }
            }
            foreach ($exits as $edge => $_) {
                if (isset($matching[$edge])) {
                    $matches[$edge][$score][] = [$sample, $connections];
                }
            }
        }

        $splits = [];
        foreach ($matches as $edge => $byScore) {
            krsort($byScore, SORT_NUMERIC);
            $best = array_key_first($byScore);
            $samples = $large = $rooms = 0;
            foreach ($byScore as $score => $layouts) {
                if ($samples >= self::TARGET_SAMPLES || $best - $score > 2) {
                    break;
                }
                foreach ($layouts as [$sample, $connections]) {
                    $size = self::branchSize($exits[$edge], $revealed, $connections, $sample, $links);
                    $samples++;
                    $large += (int) ($size >= self::LARGE_BRANCH);
                    $rooms += $size;
                }
            }
            if ($samples >= self::MIN_SAMPLES && $large * 2 >= $samples) {
                $split = [
                    'cell' => $exits[$edge],
                    'edge' => $edge,
                    'basis' => 'samples',
                    'expectedRooms' => round($rooms / $samples, 1),
                    'share' => round($large / $samples, 2),
                    'samples' => $samples,
                ];
                $best = $splits[$split['cell']] ?? null;
                if ($best === null || [$split['share'], $split['expectedRooms']] > [$best['share'], $best['expectedRooms']]) {
                    $splits[$split['cell']] = $split;
                }
            }
        }
        return $splits;
    }

    private static function unexploredCapacity(int $revealed, array $links): array
    {
        $seen = $revealed;
        $capacity = [];
        $regions = [];
        for ($cell = 0; $cell < 36; $cell++) {
            if (($seen & (1 << $cell)) !== 0) {
                continue;
            }
            $seen |= 1 << $cell;
            $component = [$cell];
            for ($index = 0; $index < count($component); $index++) {
                foreach ($links[$component[$index]] as [$neighbor]) {
                    if (($seen & (1 << $neighbor)) === 0) {
                        $seen |= 1 << $neighbor;
                        $component[] = $neighbor;
                    }
                }
            }
            foreach ($component as $member) {
                $capacity[$member] = count($component);
                $regions[$member] = $cell;
            }
        }
        return [$capacity, $regions];
    }

    public static function edges(): iterable
    {
        for ($row = 0; $row < 6; $row++) {
            for ($column = 0; $column < 5; $column++) {
                $cell = $row * 6 + $column;
                yield $row * 11 + $column => [$cell, $cell + 1];
            }
            if ($row < 5) {
                for ($column = 0; $column < 6; $column++) {
                    $cell = $row * 6 + $column;
                    yield $row * 11 + 5 + $column => [$cell, $cell + 6];
                }
            }
        }
    }

    private static function branchSize(int $start, int $revealed, int $connections, string $sample, array $links): int
    {
        $seen = $revealed | (1 << $start);
        $pending = [$start];
        $rooms = [];
        while ($pending !== []) {
            $cell = array_pop($pending);
            $id = $sample[$cell];
            if (str_contains('13456', $id)) {
                if ($id !== '3' && $id !== '1') {
                    $rooms["cell:$cell"] = true;
                }
                continue;
            }
            // Puzzle cells share a type ID in the source, but each is a separate room.
            $rooms[str_contains('123456', $id) ? "cell:$cell" : $id] = true;
            foreach ($links[$cell] as [$neighbor, $bit]) {
                if (($connections & $bit) !== 0 && ($seen & (1 << $neighbor)) === 0) {
                    $seen |= 1 << $neighbor;
                    $pending[] = $neighbor;
                }
            }
        }
        // A sample can have a different footprint from the real map. Don't count rooms already touched.
        for ($cell = 0; $cell < 36; $cell++) {
            if (($revealed & (1 << $cell)) !== 0) {
                unset($rooms[$sample[$cell]]);
            }
        }
        return count($rooms);
    }

    private static function samples(): array
    {
        $samples = file(__DIR__ . '/Data/dungeon-split-samples.txt', FILE_IGNORE_NEW_LINES | FILE_SKIP_EMPTY_LINES);
        if ($samples === false) {
            throw new RuntimeException('Dungeon split samples are unavailable.');
        }
        return array_filter($samples, static fn (string $sample): bool => !str_starts_with($sample, '#'));
    }
}
