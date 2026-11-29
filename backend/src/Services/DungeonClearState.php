<?php

declare(strict_types=1);

namespace Jonesmod\Services;

use Jonesmod\Http\ApiError;

final class DungeonClearState
{
    private const PREDICTION_RULES = 3;

    public function update(array $session, string $id, array $update, int $now): array
    {
        $observers = $session['observers'] ?? [];
        $observers = array_filter($observers, static fn (array $entry): bool => $entry['at'] > $now - 20);
        $previous = $observers[$id] ?? null;
        if ($previous === null && count($observers) >= 5) {
            throw new ApiError(409, 'dungeon_party_full');
        }
        if ($previous === null || $previous['update']['sequence'] < $update['sequence']) {
            $observers[$id] = ['at' => $now, 'update' => $update];
        } elseif ($previous['update'] === $update) {
            $observers[$id]['at'] = $now;
        }
        uasort($observers, static fn (array $a, array $b): int => $a['update']['sequence'] <=> $b['update']['sequence']);
        $session['observers'] = $observers;
        $rooms = $session['rooms'] ?? [];
        $geometry = $session['geometry'] ?? ['revealed' => '000000000', 'unexplored' => '000000000',
            'blood' => '000000000', 'doors' => '000000000000000', 'entrance' => null];
        $players = [];
        $soloTesting = false;
        $timings = $session['timings'] ?? [];
        $historyEnabled = ($session['historyEnabled'] ?? false) || $update['history'];
        $bloodOpen = $session['bloodOpen'] ?? false;
        foreach ($observers as $observer => $entry) {
            $snapshot = $entry['update'];
            $players[$observer] = $snapshot['player'];
            $soloTesting = $soloTesting || ($snapshot['soloTesting'] ?? false);
            $bloodOpen = $bloodOpen || $snapshot['bloodOpen'];
            foreach (['revealed' => 9, 'unexplored' => 9, 'doors' => 15, 'witherDoors' => 15, 'blood' => 9] as $key => $width) {
                $geometry[$key] = sprintf('%0' . $width . 'x',
                    (int) hexdec($geometry[$key] ?? '0') | (int) hexdec($snapshot['geometry'][$key] ?? '0'));
            }
            $geometry['entrance'] ??= $snapshot['geometry']['entrance'];
            foreach ($snapshot['rooms'] as $cell => $room) {
                $previousRoom = $rooms[$cell] ?? [];
                $room['clear'] = $room['clear'] || ($previousRoom['clear'] ?? false);
                $room['complete'] = $room['complete'] || ($previousRoom['complete'] ?? false);
                $room['total'] = $room['total'] ?? $previousRoom['total'] ?? null;
                $room['found'] = max($room['found'], $previousRoom['found'] ?? null);
                if ($room['name'] === '') {
                    $room['name'] = $previousRoom['name'] ?? '';
                }
                $timings[$cell]['seen'] ??= $now;
                if ($room['clear']) {
                    $timings[$cell]['clear'] ??= $now;
                }
                $rooms[$cell] = $room;
            }
        }
        foreach ($observers as $entry) {
            foreach ($entry['update']['party'] as $member => $player) {
                $players[$member] ??= $player;
            }
        }
        ksort($players);
        ksort($rooms);
        $known = (int) hexdec($geometry['revealed']);
        $geometry['unexplored'] = sprintf('%09x', (int) hexdec($geometry['unexplored']) & ~$known);
        $geometry['blood'] = sprintf('%09x', (int) hexdec($geometry['blood']) & ~$known);
        $validDoors = 0;
        foreach (DungeonSplitPredictor::edges() as $edge => [$a, $b]) {
            if (($known & ((1 << $a) | (1 << $b))) !== 0) {
                $validDoors |= 1 << $edge;
            }
        }
        $geometry['doors'] = sprintf('%015x', (int) hexdec($geometry['doors']) & $validDoors);
        $terminals = 0;
        $types = str_repeat('.', 36);
        foreach ($rooms as $cell => $room) {
            if (in_array($room['type'], ['blood', 'puzzle', 'trap', 'miniboss'], true)) {
                $terminals |= 1 << $cell;
            }
            $types[$cell] = match ($room['type']) {
                'entrance' => '1', 'fairy' => '2', 'blood' => '3', 'puzzle' => '4', 'trap' => '5', 'miniboss' => '6',
                default => 's',
            };
        }
        $geometry['terminals'] = sprintf('%09x', $terminals);
        $geometry['types'] = $types;
        $previousGeometry = $session['geometry'] ?? null;
        $predictionChanged = $geometry !== $previousGeometry
            || ($session['predictionRules'] ?? null) !== self::PREDICTION_RULES;
        if ($predictionChanged) {
            $session['predictions'] = (new DungeonSplitPredictor())->predict($geometry);
            $session['predictionRules'] = self::PREDICTION_RULES;
            $session['geometryVersion'] = ($session['geometryVersion'] ?? 0) + 1;
            if ($historyEnabled) {
                foreach ($session['predictions']['splits'] as $prediction) {
                    $session['observedPredictions'][$prediction['cell']] ??= $prediction;
                }
            }
        }
        $bloodCell = null;
        $blood = (int) hexdec($geometry['blood']);
        for ($cell = 0; $cell < 36; $cell++) {
            if (($rooms[$cell]['type'] ?? null) === 'blood' || ($blood & (1 << $cell)) !== 0) {
                $bloodCell = $cell;
                break;
            }
        }
        $planner = new DungeonClearPlanner();
        $groups = array_column($rooms, 'group');
        if ($geometry !== $previousGeometry || $groups !== ($session['groups'] ?? null)) {
            $session['graph'] = $planner->graph($geometry, $rooms);
            $session['groups'] = $groups;
        }
        $soloTesting = $soloTesting && count($players) === 1;
        $state = compact('geometry', 'rooms', 'players', 'bloodOpen', 'bloodCell', 'soloTesting');
        $state['graph'] = $session['graph'];
        $state['agedPuzzles'] = [];
        foreach ($rooms as $cell => $room) {
            if ($room['type'] === 'puzzle' && !$room['clear'] && $now - $timings[$cell]['seen'] >= 25) {
                $state['agedPuzzles'][$cell] = true;
            }
        }
        $entrance = $geometry['entrance'];
        $firstChoices = [];
        foreach (DungeonSplitPredictor::edges() as $edge => [$a, $b]) {
            if (((int) hexdec($geometry['doors']) & (1 << $edge)) !== 0 && ($a === $entrance || $b === $entrance)) {
                $other = $a === $entrance ? $b : $a;
                if (($rooms[$other]['type'] ?? '') === 'standard') {
                    $firstChoices[] = $other;
                }
            }
        }
        $state['firstRoom'] = count($firstChoices) === 1 ? $firstChoices[0] : null;
        $fingerprint = hash('sha256', json_encode($state, JSON_THROW_ON_ERROR | JSON_INVALID_UTF8_SUBSTITUTE));
        $session['recalculated'] = $predictionChanged || $fingerprint !== ($session['fingerprint'] ?? '');
        if ($session['recalculated']) {
            $session['plan'] = $planner->plan($state, $session['predictions'],
                $session['plan']['assignments'] ?? []);
            $session['version'] = ($session['version'] ?? 0) + 1;
        }
        $session['fingerprint'] = $fingerprint;
        $session['geometry'] = $geometry;
        $session['rooms'] = $rooms;
        $session['bloodOpen'] = $bloodOpen;
        $session['timings'] = $timings;
        $session['historyEnabled'] = $historyEnabled;
        $session['recorded'] ??= false;
        if (($observers[$id]['update']['sequence'] ?? -1) === $update['sequence'] && $update['history']
            && $update['finished']) {
            $session['recorded'] = true;
        }
        return $session;
    }
}
