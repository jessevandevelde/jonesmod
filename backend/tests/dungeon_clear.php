<?php

declare(strict_types=1);

use Jonesmod\Controllers\DungeonClearController;
use Jonesmod\Services\DungeonClearPlanner;
use Jonesmod\Services\DungeonClearState;
use Jonesmod\Services\DungeonSplitPredictor;

require dirname(__DIR__) . '/bootstrap.php';

$fixture = json_decode(file_get_contents(__DIR__ . '/fixtures/m7-clear.json'), true, 32, JSON_THROW_ON_ERROR);
$planner = new DungeonClearPlanner();
$predictor = new DungeonSplitPredictor();
$relay = new DungeonClearState();
$checks = 0;

function check(bool $condition, string $name): void
{
    global $checks;
    if (!$condition) {
        throw new RuntimeException("Failed: $name");
    }
    $checks++;
}

function member(string $class, ?int $cell = 0, bool $mod = true, ?int $firstRoom = 1, bool $working = false): array
{
    return compact('class', 'cell', 'mod', 'firstRoom', 'working');
}

function room(int $group, string $type = 'standard', bool $clear = false, ?int $found = null,
    ?int $total = null, string $name = ''): array
{
    return compact('group', 'type', 'clear', 'found', 'total', 'name') + ['complete' => false];
}

$state = [
    'geometry' => ['doors' => '000000000000007'],
    'rooms' => [0 => room(0, 'entrance', true), 1 => room(1, 'standard', true, 0, 2)],
    'players' => ['B' => member('berserk'), 'T' => member('tank'), 'A' => member('archer'),
        'H' => member('healer'), 'M' => member('mage')],
    'bloodOpen' => false, 'bloodCell' => 10, 'firstRoom' => 1,
];
$predictions = ['splits' => $fixture['splits']];
$start = $planner->plan($state, $predictions);
$a = $start['assignments'];
check($a['B']['key'] === 'split:8', 'Berserk opens the largest branch');
check($a['T']['state'] === 'FIRST_ROOM_SECRETS' && $a['T']['cell'] === 1, 'Tank starts on first-room secrets');
check($a['A'] === $a['H'] && $a['H'] === $a['M'] && $a['M']['state'] === 'BLOOD_RUSHING', 'coordinated Blood rush');
$solo = $state;
$solo['players'] = ['A' => member('archer')];
check($planner->plan($solo, $predictions)['assignments']['A']['state'] === 'BLOOD_RUSHING',
    'solo testing must be enabled explicitly');
$solo['soloTesting'] = true;
foreach (DungeonClearPlanner::CLASSES as $class) {
    $solo['players']['A'] = member($class);
    $assignment = $planner->plan($solo, $predictions)['assignments']['A'];
    if ($class === 'tank') {
        check($assignment['state'] === 'FIRST_ROOM_SECRETS' && $assignment['cell'] === 1,
            'solo Tank secrets first room even when it already has a white clear check');
    } else {
        check($assignment['key'] === 'split:8', "solo testing assigns a split to $class before Blood");
    }
}
$solo['players']['H'] = member('healer');
check($planner->plan($solo, $predictions)['assignments']['H']['state'] === 'BLOOD_RUSHING',
    'solo testing cannot change a multiplayer roster');
$state['rooms'][1]['found'] = 2;
$afterSecrets = $planner->plan($state, $predictions, $a)['assignments'];
check($afterSecrets['T']['state'] === 'SPLIT_EXPLORATION', 'Tank takes a split before Blood');
check($afterSecrets['A']['state'] === 'BLOOD_RUSHING', 'Archer still rushes before opening');
$state['bloodOpen'] = true;
$state['players']['B']['cell'] = 8;
$state['players']['T']['cell'] = 16;
$afterBlood = $planner->plan($state, $predictions, $afterSecrets)['assignments'];
check($afterBlood['M']['state'] === 'BLOOD_CAMPING', 'Mage camps after opening');
check($afterBlood['A']['key'] === 'split:24', 'Archer takes largest unclaimed split');
check($afterBlood['B']['status'] === 'active', 'active assignment stability');

$tankRun = $state;
$tankRun['bloodOpen'] = false;
$tankRun['bloodCell'] = 3;
$tankRun['players'] = ['T' => member('tank', 1)];
$tankRun['rooms'] = [0 => room(0, 'entrance', true), 1 => room(1, 'standard', true, 2, 3),
    2 => room(2, 'standard', true, 0, 0)];
$tankRun['geometry'] = ['doors' => sprintf('%015x', 7 | (1 << 6) | (1 << 7))];
$rushSplit = ['cell' => 8, 'origin' => 2, 'expectedRooms' => 7];
$sideSplit = ['cell' => 7, 'origin' => 1, 'expectedRooms' => 2];
$twoSplits = ['splits' => [$rushSplit, $sideSplit]];
$tankPick = fn (array $run, array $offers) => $planner->plan($run, $offers)['assignments']['T'];
foreach ([false, true] as $soloMode) {
    $tankRun['soloTesting'] = $soloMode;
    $tankRun['rooms'][1]['clear'] = false;
    $tankRun['rooms'][1]['found'] = 3;
    check($tankPick($tankRun, $twoSplits)['state'] === 'FIRST_ROOM_CLEARING', 'Tank must clear first room even at 3/3');
    $tankRun['rooms'][1]['found'] = 2;
    check($tankPick($tankRun, $twoSplits)['state'] === 'FIRST_ROOM_CLEARING', 'Tank clears first room before doing its secrets');
    $tankRun['rooms'][1]['clear'] = true;
    check($tankPick($tankRun, $twoSplits)['state'] === 'FIRST_ROOM_SECRETS', '2/3 holds Tank in first room');
    $tankRun['bloodOpen'] = true;
    check($tankPick($tankRun, $twoSplits)['state'] === 'FIRST_ROOM_SECRETS', 'Blood opening does not release Tank early');
    $tankRun['bloodOpen'] = false;
    $tankRun['rooms'][1]['found'] = 3;
    check($tankPick($tankRun, $twoSplits)['cell'] === 7, 'Tank takes the independent exit after 3/3');
    check($tankPick($tankRun, ['splits' => [$rushSplit]])['cell'] === 8, 'Tank can share the approach if it is the only option');
}
$tankRun['soloTesting'] = false;
$tankRun['bloodCell'] = null;
$tankRun['geometry']['witherDoors'] = sprintf('%015x', 1 << 7);
check($tankPick($tankRun, $twoSplits)['cell'] === 7, 'a visible Wither door identifies the rush exit without teammates or Blood');
unset($tankRun['geometry']['witherDoors']);
$tankRun['players']['M'] = member('mage', 2, false);
check($tankPick($tankRun, $twoSplits)['cell'] === 7, 'a visible rusher indicates the route before Blood is located');
$tankRun['rooms'][1]['found'] = null;
$tankRun['rooms'][1]['total'] = null;
check($tankPick($tankRun, $twoSplits)['state'] === 'FIRST_ROOM_SECRETS', 'unknown secret total does not release Tank');
$tankRun['rooms'][1]['complete'] = true;
check($tankPick($tankRun, $twoSplits)['cell'] === 7, 'a green check releases Tank when the count is missing');

foreach (DungeonClearPlanner::CLASSES as $class) {
    $run = $state;
    $run['soloTesting'] = true;
    $run['firstRoom'] = 6;
    $run['players'] = ['owner' => member($class, 35, true, 6)];
    $run['rooms'] = [0 => room(0, 'entrance', true), 6 => room(6, 'standard', true, 0, 0)];
    $run['geometry'] = ['doors' => sprintf('%015x', 1 | (1 << 5) | (1 << 11))];
    $entry = ['cell' => 1, 'origin' => 0, 'expectedRooms' => 2];
    $other = ['cell' => 7, 'origin' => 6, 'expectedRooms' => 7];
    $pick = fn (array $frame, array $splits, array $previous = []) =>
        $planner->plan($frame, ['splits' => $splits], $previous)['assignments'];
    $current = $pick($run, [$entry]);
    $current = $pick($run, [$entry, $other], $current);
    check($current['owner']['cell'] === 1, "$class keeps the distant split when a larger split appears");
    $run['rooms'][1] = room(1);
    $run['geometry']['doors'] = sprintf('%015x', 3 | (1 << 5) | (1 << 11));
    $current = $pick($run, [$other], $current);
    check($current['owner']['cell'] === 1, "$class keeps the room after its prediction disappears on reveal");
    $run['rooms'][1]['clear'] = true;
    $run['players']['owner']['cell'] = 2;
    $current = $pick($run, [$other], $current);
    check($current['owner']['cell'] === 2, "$class explores the visible exit after the white check");
    $run['rooms'][1]['total'] = 3;
    $run['rooms'][1]['found'] = 2;
    $current = $pick($run, [$other], $current);
    $run['rooms'][2] = room(2, 'standard', false, 0, 3);
    $current = $pick($run, [$other], $current);
    check($current['owner']['cell'] === 2 && $current['owner']['branch']['entry'] === 1,
        "$class clears the second room while the first is at 2/3");
    $run['rooms'][2] = room(2, 'standard', true, 0, 3);
    $current = $pick($run, [$other], $current);
    check($current['owner']['cell'] === 2 && $current['owner']['branch']['entry'] === 1,
        "$class keeps the split while its last room has outstanding secrets");
    $run['rooms'][2]['complete'] = true;
    $current = $pick($run, [$other], $current);
    check($current['owner']['cell'] === 1 && $current['owner']['reason'] === 'Finish the secrets in this room',
        "$class backtracks for the missed secret before switching splits");
    $run['players']['owner']['cell'] = 7;
    $current = $pick($run, [$other], $current);
    check($current['owner']['cell'] === 1, "$class keeps the secret target while travelling back");
    $run['rooms'][1]['found'] = 3;
    $current = $pick($run, [$other], $current);
    check($current['owner']['cell'] === 7 && $current['owner']['branch']['entry'] === 7,
        "$class selects a new split after the last secret is collected");
}

$team = $state;
$team['rooms'] = [0 => room(0, 'entrance', true), 1 => room(1), 2 => room(2), 6 => room(6, 'standard', true)];
$team['geometry'] = ['doors' => sprintf('%015x', 3 | (1 << 5) | (1 << 11))];
$team['players'] = ['B' => member('berserk', 35)];
$holds = $planner->plan($team, ['splits' => []])['assignments'];
$team['rooms'][1]['clear'] = true;
$team['rooms'][1]['total'] = 0;
$team['players']['A'] = member('archer');
$continued = $planner->plan($team, ['splits' => [$other]], $holds)['assignments'];
check($continued['B']['cell'] === 2 && $continued['A']['cell'] === 7,
    'confirmed branch stays reserved across its first room clear and another player joining');
$team['rooms'][2]['clear'] = true;
$team['rooms'][2]['found'] = 1;
$team['rooms'][2]['total'] = 2;
$team['rooms'][8] = room(2, 'standard', true, 2, 2);
$team['geometry']['blood'] = sprintf('%09x', 1 << 3);
$team['geometry']['doors'] = sprintf('%015x', 7 | (1 << 5) | (1 << 11));
$finishedBranch = $planner->plan($team, ['splits' => []], $continued)['assignments'];
check(!isset($finishedBranch['B']['branch']), 'all secrets on another tile of the same room release it even with a Blood doorway');

$shortMap = ['revealed' => sprintf('%09x', ((1 << 36) - 1) ^ ((1 << 8) | (1 << 9))),
    'unexplored' => '000000300', 'doors' => '000000000001000'];
check($predictor->predict($shortMap)['splits'] === [], 'short pockets are not splits');
$unconnected = ['revealed' => '000000001', 'unexplored' => '0000001c0', 'doors' => '000000000000000'];
check($predictor->predict($unconnected) === ['splits' => [], 'specials' => []],
    'three adjacent gray cells without a visible door are not splits');
$unconnected['doors'] = '000000000000020';
check(array_column($predictor->predict($unconnected)['splits'], 'cell') === [6],
    'only the cell with a visible door is a split candidate');
$unconnected['terminals'] = '000000001';
check($predictor->predict($unconnected)['splits'] === [], 'a doorway from a terminal does not start a split');

$support = $state;
$support['players'] = ['H' => member('healer')];
check($planner->plan($support, ['splits' => [$fixture['splits'][2]]])['assignments']['H']['key'] === 'split:24',
    'Healer takes a small split');
$support['players']['A'] = member('archer');
$support['rooms'][2] = room(2, 'puzzle', false, null, null, 'Quiz');
$puzzlePlan = $planner->plan($support, ['splits' => []]);
check($puzzlePlan['assignments']['H']['key'] === 'puzzle:2', 'Healer wins nearby puzzle tie');
check(in_array(2, $puzzlePlan['urgent'], true), 'Quiz is marked urgent');
unset($support['players']['H']);
check($planner->plan($support, ['splits' => []])['assignments']['A']['key'] === 'puzzle:2',
    'Archer takes Quiz when Healer is unavailable');
$support['players']['H'] = member('healer', 3, true, 1, true);
$support['rooms'][3] = room(3, 'puzzle', false, null, null, 'Water Board');
$parallel = $planner->plan($support, ['splits' => []])['assignments'];
check($parallel['A']['key'] === 'puzzle:2' && $parallel['H']['key'] === 'puzzle:3', 'parallel puzzle distribution');
check($parallel['H']['status'] === 'active', 'working puzzle is stable');
$support['rooms'][3]['clear'] = true;
check(($planner->plan($support, ['splits' => []], $parallel)['assignments']['H']['key'] ?? '') !== 'puzzle:3',
    'completed puzzle releases its reservation');
$support['rooms'][2]['clear'] = true;
$support['rooms'][4] = room(4, 'standard', true, 1, 3);
check(in_array('secrets:4', array_column($planner->plan($support, ['splits' => []])['assignments'], 'key'), true),
    'remaining secrets become the priority');

$geometry = $fixture['opening'];
$ordinary = $predictor->predict($geometry);
check(array_column($ordinary['splits'], 'cell') === [8, 16], 'visible map prediction fixture');
$geometry['blood'] = '000010000';
check(!in_array(16, array_column($predictor->predict($geometry)['splits'], 'cell'), true), 'Blood is never a split');
check($ordinary['specials'] === [5], 'boxed-in terminal candidate');
$duplicate = $predictions;
$duplicate['splits'][1]['region'] = $duplicate['splits'][0]['region'];
$duplicate['splits'] = array_slice($duplicate['splits'], 0, 2);
$support['rooms'] = [];
$support['players'] = ['B' => member('berserk'), 'A' => member('archer')];
$assigned = $planner->plan($support, $duplicate)['assignments'];
check(count(array_filter($assigned, static fn (array $a): bool => $a['state'] === 'SPLIT_EXPLORATION')) === 1,
    'two exits into one predicted region get one assignment');
$support['players']['U'] = member('tank', 8, false);
$covered = $planner->plan($support, $predictions);
check(!isset($covered['assignments']['U']) && $covered['debug']['players']['U']['mod'] === false,
    'non-mod player contributes coverage only');
$support['geometry']['doors'] = '000000000000003';
$support['rooms'] = [0 => room(0, 'entrance', true), 1 => room(1), 2 => room(2)];
$confirmed = $planner->plan($support, ['splits' => []]);
check(($confirmed['confirmed'][0]['cell'] ?? null) === 1, 'revealed connected branch becomes confirmed');
$support['rooms'][2]['type'] = 'trap';
check($planner->plan($support, ['splits' => []])['confirmed'] === [], 'trap cannot extend a confirmed branch');
$support['rooms'][2]['type'] = 'puzzle';
check($planner->plan($support, ['splits' => []])['confirmed'] === [], 'puzzle cannot extend a confirmed branch');

$body = ['floor' => 'M7', 'geometry' => $fixture['opening'], 'rooms' => [], 'player' => member('berserk'),
    'sequence' => 10, 'party' => [], 'bloodOpen' => false];
$soloRequest = array_replace($body, ['floor' => 'F7', 'soloTesting' => true, 'history' => true]);
$soloObservation = DungeonClearController::observation($soloRequest);
check($soloObservation['soloTesting'] && !$soloObservation['history'], 'F7 accepts solo testing observations');
$soloObservation['player'] = member('archer');
$soloObservation['bloodOpen'] = true;
$standalone = $relay->update([], 'A', $soloObservation, 100);
check($standalone['plan']['assignments']['A']['state'] === 'SPLIT_EXPLORATION',
    'a solo F7 snapshot gives Archer a split without a shared run');
try {
    DungeonClearController::observation(array_replace($soloRequest, ['soloTesting' => false]));
    check(false, 'F7 requires explicit solo testing');
} catch (\Jonesmod\Http\ApiError $error) {
    check($error->status === 400, 'F7 requires explicit solo testing');
}
$update = DungeonClearController::observation($body);
$session = $relay->update([], 'B', $update, 100);
check(isset($session['plan']['assignments']['B']), 'incomplete live state');
$repeated = $relay->update($session, 'B', $update, 102);
check(!$repeated['recalculated'] && $repeated['version'] === $session['version'], 'duplicate update reuses cached plan');
$update['sequence'] = 9;
$update['player']['cell'] = 35;
$older = $relay->update($repeated, 'B', $update, 103);
check(!$older['recalculated'] && $older['observers']['B']['update']['player']['cell'] === 0,
    'an older request cannot overwrite a newer update');
$update['player'] = member('mage');
$next = $relay->update($older, 'M', $update, 125);
check(!isset($next['plan']['assignments']['B']), 'stale observers and their assignments expire');
check($next['geometryVersion'] === $session['geometryVersion'], 'roster changes reuse geometry');
if (in_array('--debug', $argv, true)) {
    echo json_encode($puzzlePlan, JSON_PRETTY_PRINT | JSON_THROW_ON_ERROR), PHP_EOL;
}

$requests = [];
foreach ([0, 5, 9, 12, 18, 24, 30, 36] as $frame => $count) {
    $count = max(1, $count);
    $message = $body;
    $message['geometry'] = ['entrance' => 0, 'revealed' => sprintf('%09x', (1 << $count) - 1),
        'unexplored' => sprintf('%09x', $count < 36 ? 1 << $count : 0),
        'doors' => '000000000000007', 'blood' => '000000000'];
    $message['bloodOpen'] = $frame >= 3;
    $message['sequence'] = $frame + 1;
    for ($i = 0; $i < $count; $i++) {
        $message['rooms'][] = ['cell' => $i] + room($i, $i === 0 ? 'entrance' : 'standard',
            $i < $count - 4 || $frame === 7, $frame === 7 ? 3 : 0, 3);
    }
    foreach (DungeonClearPlanner::CLASSES as $class) {
        $message['player'] = member($class, max(0, $count - 2));
        $requests[] = [$class, 1000 + $frame * 6, $message];
    }
}

$times = [];
$maxBytes = 0;
for ($run = 0; $run < 20; $run++) {
    $current = [];
    foreach ($requests as [$role, $now, $message]) {
        $started = hrtime(true);
        $json = json_encode($message, JSON_THROW_ON_ERROR);
        $current = $relay->update($current, $role,
            DungeonClearController::observation(json_decode($json, true, 16, JSON_THROW_ON_ERROR)), $now);
        $times[] = (hrtime(true) - $started) / 1e6;
        $maxBytes = max($maxBytes, strlen($json));
    }
}
sort($times);
printf("%d checks passed. %d simulated updates, median %.3f ms, p95 %.3f ms, max payload %d bytes.\n",
    $checks, count($times), $times[intdiv(count($times), 2)], $times[(int) (count($times) * 0.95)], $maxBytes);
