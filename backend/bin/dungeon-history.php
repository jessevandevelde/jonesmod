<?php

declare(strict_types=1);

use Jonesmod\Config;
use Jonesmod\Database\Queries;

require dirname(__DIR__) . '/bootstrap.php';

$db = new Queries((new Config(dirname(__DIR__) . '/.env'))->connect());
$rooms = [];
$layouts = 0;
$resolved = [];
foreach ($db->run('SELECT layout FROM dungeon_clear_history ORDER BY recorded_at DESC LIMIT 1000') as $row) {
    $layouts++;
    $layout = json_decode($row['layout'], true, 16, JSON_THROW_ON_ERROR);
    foreach ($layout['secondsFromDiscovery'] ?? [] as $cell => $seconds) {
        $room = $layout['rooms'][$cell] ?? [];
        if (($room['group'] ?? null) === $cell) {
            $rooms[$room['name'] === '' ? $room['type'] : $room['name']][] = $seconds;
        }
    }
    foreach ($layout['predictions'] ?? [] as $cell => $prediction) {
        $actual = $layout['rooms'][$cell]['type'] ?? null;
        if ($actual !== null) {
            $resolved[$prediction['basis']][$actual] = ($resolved[$prediction['basis']][$actual] ?? 0) + 1;
        }
    }
}
$duration = [];
foreach ($rooms as $name => $times) {
    sort($times, SORT_NUMERIC);
    $duration[$name] = ['observations' => count($times), 'medianSecondsFromDiscovery' => $times[intdiv(count($times), 2)]];
}
echo json_encode(['layouts' => $layouts, 'roomDurations' => $duration,
    'observedTypesByPredictionBasis' => $resolved], JSON_PRETTY_PRINT | JSON_THROW_ON_ERROR), PHP_EOL;
