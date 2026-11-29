<?php

declare(strict_types=1);

namespace Jonesmod\Services;

use Jonesmod\Http\ApiError;
use RuntimeException;

final class DungeonRoomPredictor
{
    private const CELLS = 36;

    private const ROOM_KINDS = [
        'A' => ['standard', '1x1'],
        'B' => ['standard', '1x2'],
        'C' => ['standard', '1x3'],
        'D' => ['standard', '1x4'],
        'E' => ['standard', 'L'],
        'F' => ['standard', '2x2'],
        'e' => ['entrance', '1x1'],
        'a' => ['fairy', '1x1'],
        'b' => ['blood', '1x1'],
        'p' => ['puzzle', '1x1'],
        't' => ['trap', '1x1'],
        'm' => ['miniboss', '1x1'],
    ];

    public function predict(mixed $observed): array
    {
        $clues = self::validateClues($observed);
        $counts = array_fill(0, self::CELLS, []);
        $targets = array_diff_key($counts, $clues);
        $sampleSize = 0;
        foreach (self::samples() as $sample) {
            foreach ($clues as $cell => $allowed) {
                if (!isset($allowed[$sample[$cell]])) {
                    continue 2;
                }
            }

            $sampleSize++;
            foreach ($targets as $cell => $_) {
                $kind = $sample[$cell];
                $counts[$cell][$kind] = ($counts[$cell][$kind] ?? 0) + 1;
            }
        }

        if ($sampleSize === 0) {
            return ['sampleSize' => 0, 'predictions' => []];
        }

        $predictions = [];
        foreach ($targets as $cell => $_) {
            $frequencies = $counts[$cell];
            ksort($frequencies, SORT_STRING);
            arsort($frequencies, SORT_NUMERIC);
            $candidates = [];
            foreach ($frequencies as $kind => $support) {
                [$type, $shape] = self::ROOM_KINDS[$kind];
                $candidates[] = [
                    'type' => $type,
                    'shape' => $shape,
                    'support' => $support,
                    'share' => round($support / $sampleSize, 4),
                ];
            }
            $predictions[] = ['cell' => $cell, 'candidates' => $candidates];
        }

        return ['sampleSize' => $sampleSize, 'predictions' => $predictions];
    }

    private static function validateClues(mixed $observed): array
    {
        if (!is_array($observed) || !array_is_list($observed) || $observed === []
            || count($observed) > self::CELLS) {
            throw new ApiError(400, 'invalid_dungeon_observations');
        }

        $clues = [];
        foreach ($observed as $clue) {
            if (!is_array($clue)) {
                throw new ApiError(400, 'invalid_dungeon_observation');
            }
            $cell = $clue['cell'] ?? null;
            $type = $clue['type'] ?? null;
            $shape = $clue['shape'] ?? null;
            if (!is_int($cell) || $cell < 0 || $cell >= self::CELLS || isset($clues[$cell])
                || ($type === null && $shape === null)) {
                throw new ApiError(400, 'invalid_dungeon_observation');
            }

            $allowed = [];
            foreach (self::ROOM_KINDS as $kind => [$candidateType, $candidateShape]) {
                if (($type === null || $type === $candidateType) && ($shape === null || $shape === $candidateShape)) {
                    $allowed[$kind] = true;
                }
            }
            if ($allowed === []) {
                throw new ApiError(400, 'invalid_dungeon_observation');
            }
            $clues[$cell] = $allowed;
        }
        return $clues;
    }

    private static function samples(): array
    {
        $path = __DIR__ . '/Data/dungeon-room-samples.txt';
        $samples = file($path, FILE_IGNORE_NEW_LINES | FILE_SKIP_EMPTY_LINES);
        if ($samples === false) {
            throw new RuntimeException('Dungeon room samples are unavailable.');
        }
        $samples = array_filter($samples, static fn (string $line): bool => !str_starts_with($line, '#'));
        if ($samples === []) {
            throw new RuntimeException('Dungeon room samples are empty.');
        }
        return $samples;
    }
}
