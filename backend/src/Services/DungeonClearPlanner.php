<?php

declare(strict_types=1);

namespace Jonesmod\Services;

final class DungeonClearPlanner
{
    public const CLASSES = ['berserk', 'tank', 'archer', 'healer', 'mage'];
    public const ROOM_TYPES = ['standard', 'entrance', 'blood', 'fairy', 'puzzle', 'trap', 'miniboss'];
    private const WEIGHTS = [
        'berserk' => ['large' => 100, 'small' => 40, 'clear' => 95, 'secrets' => 50, 'puzzle' => 70, 'long' => 90, 'trap' => 70],
        'tank' => ['large' => 90, 'small' => 65, 'clear' => 85, 'secrets' => 70, 'puzzle' => 75, 'long' => 95, 'trap' => 75],
        'archer' => ['large' => 100, 'small' => 40, 'clear' => 95, 'secrets' => 50, 'puzzle' => 70, 'long' => 90, 'trap' => 70],
        'healer' => ['large' => 20, 'small' => 80, 'clear' => 30, 'secrets' => 100, 'puzzle' => 90, 'long' => 100, 'trap' => 90],
    ];
    private const PUZZLE_SECONDS = ['quiz' => 40, 'water board' => 35, 'ice fill' => 30, 'creeper beams' => 20];

    public function __construct(
        private readonly array $weights = self::WEIGHTS,
        private readonly array $puzzleSeconds = self::PUZZLE_SECONDS,
    ) {
    }

    public function plan(array $state, array $predictions, array $previous = []): array
    {
        $started = hrtime(true);
        $rooms = $state['rooms'];
        $progress = [];
        foreach ($rooms as $cell => $room) {
            $group = $room['group'] ?? $cell;
            if (($room['clear'] ?? false) || ($room['complete'] ?? false)) {
                $progress[$group]['cleared'] = true;
            }
            if (self::secretsDone($room)) {
                $progress[$group]['secretsDone'] = true;
            }
        }
        $players = $state['players'];
        $bloodOpen = $state['bloodOpen'];
        $soloTesting = ($state['soloTesting'] ?? false) && count($players) === 1;
        $graph = $state['graph'] ?? $this->graph($state['geometry'], $rooms);
        $confirmed = $this->knownBranches($rooms, $graph);
        $splits = array_column([...$confirmed, ...$predictions['splits']], null, 'cell');
        $objectives = $this->objectives($rooms, $splits);
        $remaining = array_sum(array_column($objectives, 'seconds'));
        $stage = !$bloodOpen ? 'early' : (count($objectives) <= max(3, count($players)) ? 'late' : 'mid');
        $assignments = $options = $coverage = $urgentCells = [];
        $used = [];
        $claims = [];
        $occupied = 0;
        foreach ($players as $id => $player) {
            $prior = $previous[$id] ?? [];
            if (!$player['mod'] || ($prior['state'] ?? null) !== 'SPLIT_EXPLORATION') {
                continue;
            }
            $entry = $prior['cell'];
            $claims[$id] = $prior['branch'] ?? $this->startBranch($entry, $splits[$entry] ?? [], $state);
            $occupied |= $claims[$id]['members'];
        }
        uasort($players, static fn (array $a, array $b): int =>
            array_search($a['class'], self::CLASSES, true) <=> array_search($b['class'], self::CLASSES, true));
        foreach ($players as $id => $player) {
            $role = $player['class'];
            $cell = $player['cell'];
            if (!$player['mod']) {
                if ($cell !== null) {
                    $coverage[$cell] = true;
                }
                continue;
            }
            if (!$soloTesting && in_array($role, ['mage', 'archer', 'healer'], true) && (!$bloodOpen || $role === 'mage')) {
                $assignments[$id] = $this->duty($bloodOpen ? 'BLOOD_CAMPING' : 'BLOOD_RUSHING', $state['bloodCell']);
                continue;
            }
            if ($role === 'tank') {
                $first = $state['firstRoom'] ?? $player['firstRoom'] ?? null;
                $group = $rooms[$first]['group'] ?? $first;
                if (!isset($progress[$group]['cleared'], $progress[$group]['secretsDone'])
                    && ($first !== null || !isset($claims[$id]))) {
                    $duty = isset($progress[$group]['cleared']) ? 'FIRST_ROOM_SECRETS' : 'FIRST_ROOM_CLEARING';
                    $assignments[$id] = $this->duty($duty, $first);
                    if ($group !== null) {
                        $used['room:' . $group] = true;
                    }
                    continue;
                }
            }
            if (isset($claims[$id])) {
                $branch = $this->advanceBranch($claims[$id], $state, $graph, $occupied & ~$claims[$id]['members'], $progress);
                if ($branch !== null) {
                    $occupied |= $branch['members'];
                    $target = $branch['target'];
                    $objective = $objectives['split:' . $target] ?? $this->objective('split', $target, 'small', 0,
                        'branch:' . $branch['entry'], 'Finish your assigned branch', null, 0,
                        isset($rooms[$target]) ? 1 : 0.3, isset($rooms[$target]));
                    if (isset($progress[$rooms[$target]['group'] ?? $target]['cleared'])) {
                        $objective['reason'] = 'Finish the secrets in this room';
                    }
                    $routes = $this->routes($cell, $graph);
                    $route = $routes[$target] ?? ($routes[$objective['origin'] ?? -1] ?? []);
                    if ($route !== [] && end($route) !== $target) {
                        $route[] = $target;
                    }
                    $assignments[$id] = $this->assignment($objective, $previous[$id]['score'] ?? 0, $route, 'active')
                        + ['branch' => $branch];
                    foreach ($objectives as $work) {
                        if (($branch['members'] & (1 << $work['cell'])) !== 0) {
                            $used[$work['reservation']] = true;
                        }
                    }
                    continue;
                }
            }
            $options[$id] = [];
        }
        foreach (array_keys($options) as $id) {
            $player = $players[$id];
            $cell = $player['cell'];
            $puzzle = $cell === null ? null : ($rooms[$cell]['group'] ?? $cell);
            $active = $puzzle === null ? null : ($objectives['puzzle:' . $puzzle] ?? null);
            if ($active !== null && $player['working'] && !isset($used[$active['reservation']])) {
                $assignments[$id] = $this->assignment($active, 1000, [$cell], 'active');
                $used[$active['reservation']] = true;
                unset($options[$id]);
            }
        }

        $horizon = $remaining / max(1, count($options));
        $openingRoles = [];
        foreach ($options as $id => $_) {
            $player = $players[$id];
            $routes = $this->routes($player['cell'], $graph);
            $tankOpening = $player['class'] === 'tank' && !$bloodOpen;
            $first = $state['firstRoom'] ?? $player['firstRoom'] ?? null;
            $rush = $tankOpening ? $this->bloodRushGroups($first, $state, $graph) : [];
            $fromFirst = $rush === [] ? [] : $this->routes($first, $graph);
            $opening = $soloTesting || match ($player['class']) {
                'berserk' => !$bloodOpen && !in_array($previous[$id]['state'] ?? null,
                    ['SPLIT_EXPLORATION', 'ROOM_CLEARING', 'PUZZLE_COMPLETION'], true),
                'archer' => $bloodOpen && in_array($previous[$id]['state'] ?? null, [null, 'BLOOD_RUSHING'], true),
                default => false,
            };
            $openingRoles[$id] = $opening;
            $weights = $this->weights[$player['class']] ?? $this->weights['berserk'];
            foreach ($objectives as $key => $objective) {
                $cell = $objective['cell'];
                $route = $routes[$objective['origin'] ?? $cell] ?? [];
                $travel = $route === [] ? 5 + ($player['cell'] === null ? 0 : self::distance($player['cell'], $cell))
                    : count($route) - 1;
                if ($route !== [] && end($route) !== $cell && $objective['kind'] === 'split') {
                    $route[] = $cell;
                }
                $urgent = $objective['kind'] === 'puzzle'
                    && ($objective['seconds'] >= 30 || isset($state['agedPuzzles'][$cell])
                        || $objective['seconds'] + 3 * $travel >= $horizon);
                if ($urgent) {
                    $urgentCells[$cell] = true;
                }
                $factors = [
                    'class' => $weights[$objective['weight']],
                    'workload' => min(25, $objective['seconds'] / 2),
                    'urgency' => $urgent ? 32 : 0,
                    'exploration' => $objective['kind'] === 'split' ? 12 + 4 * $objective['size'] : 0,
                    'access' => $objective['kind'] === 'clear' ? 4 * count($graph[$cell]) : 0,
                    'travel' => -min(55, 5 * $travel),
                    'coverage' => isset($coverage[$cell]) || isset($coverage[$objective['origin'] ?? $cell]) ? -45 : 0,
                    'certainty' => -20 * (1 - $objective['confidence']),
                    'stability' => ($previous[$id]['key'] ?? null) === $key
                        && ($previous[$id]['status'] ?? '') !== 'completed' ? 22 : 0,
                    'opening' => $opening && $objective['kind'] === 'split'
                        ? 110 + $objective['size'] * 13 : 0,
                ];
                $score = array_sum($factors);
                $option = $this->assignment($objective, $score, $route, $player['cell'] === $cell ? 'active'
                    : ($objective['confirmed'] ? 'confirmed' : 'predicted'));
                $option['urgent'] = $urgent;
                $option['factors'] = $factors;
                $option['travelSeconds'] = $travel * 3;
                $option['completionSeconds'] = $travel * 3 + $objective['seconds'];
                if ($tankOpening) {
                    $targetGroup = $rooms[$cell]['group'] ?? $cell;
                    $overlap = isset($rush[$targetGroup]) ? 2 : 0;
                    $approach = $objective['origin'] ?? $cell;
                    foreach ($fromFirst[$approach] ?? [$approach] as $step) {
                        if (isset($rush[$rooms[$step]['group'] ?? $step])) {
                            $overlap = max(1, $overlap);
                            break;
                        }
                    }
                    $option['rushOverlap'] = $overlap;
                }
                if ($stage === 'late' && $travel >= 5) {
                    foreach ($players as $teammate => $position) {
                        if ($teammate !== $id && $position['cell'] !== null
                            && self::distance($position['cell'], $cell) <= 1) {
                            $option['leapCell'] = $position['cell'];
                            break;
                        }
                    }
                }
                $options[$id][] = $option;
            }
            usort($options[$id], static fn (array $a, array $b): int =>
                ($b['score'] <=> $a['score']) ?: ($a['cell'] <=> $b['cell']));
        }

        $beam = [['score' => 0, 'used' => $used, 'assignments' => $assignments]];
        foreach ($options as $id => $choices) {
            $next = [];
            foreach ($beam as $combination) {
                $idle = $combination;
                $idle['assignments'][$id] = $this->duty($stage === 'late' ? 'FINAL_CLEANUP' : 'AVAILABLE', null);
                $next[] = $idle;
                $largest = 0;
                $minOverlap = 2;
                if (isset($choices[0]['rushOverlap'])) {
                    foreach ($choices as $choice) {
                        if ($choice['score'] > 0 && !isset($combination['used'][$choice['reservation']])) {
                            $minOverlap = min($minOverlap, $choice['rushOverlap']);
                            if ($minOverlap === 0) {
                                break;
                            }
                        }
                    }
                }
                if ($openingRoles[$id]) {
                    foreach ($choices as $choice) {
                        if ($choice['state'] === 'SPLIT_EXPLORATION' && ($choice['rushOverlap'] ?? 0) <= $minOverlap
                            && !isset($combination['used'][$choice['reservation']])) {
                            $largest = max($largest, $choice['size']);
                        }
                    }
                }
                $accepted = 0;
                foreach ($choices as $choice) {
                    if ($choice['score'] <= 0 || isset($combination['used'][$choice['reservation']])
                        || ($choice['rushOverlap'] ?? 0) > $minOverlap) {
                        continue;
                    }
                    if ($largest > 0 && ($choice['state'] !== 'SPLIT_EXPLORATION' || $choice['size'] < $largest)) {
                        continue;
                    }
                    $candidate = $combination;
                    $candidate['score'] += $choice['score'];
                    $candidate['assignments'][$id] = $choice;
                    $candidate['used'][$choice['reservation']] = true;
                    $next[] = $candidate;
                    if (++$accepted === 8) {
                        break;
                    }
                }
            }
            usort($next, static fn (array $a, array $b): int => $b['score'] <=> $a['score']);
            $beam = array_slice($next, 0, 48);
        }
        $chosen = $beam[0]['assignments'];
        foreach ($chosen as $id => $assignment) {
            if ($assignment['state'] === 'SPLIT_EXPLORATION' && !isset($assignment['branch'])) {
                $entry = $assignment['cell'];
                $chosen[$id]['branch'] = $this->startBranch($entry, $splits[$entry], $state);
            }
        }
        if ($stage === 'late') {
            foreach ($chosen as $id => $assignment) {
                if ($assignment['state'] !== 'FINAL_CLEANUP') {
                    continue;
                }
                foreach ($chosen as $other => $work) {
                    if ($other !== $id && $work['state'] === 'SPLIT_EXPLORATION' && ($work['size'] ?? 0) >= 4) {
                        $chosen[$id] = $this->duty('HELPING_TEAMMATE', $work['cell'])
                            + ['reason' => 'Help finish the largest remaining branch'];
                        break;
                    }
                }
            }
        }
        $changes = [];
        foreach ($previous as $id => $prior) {
            $key = $prior['key'] ?? null;
            if ($key !== null && $key !== ($chosen[$id]['key'] ?? null)) {
                $changes[$id] = ['previous' => $key, 'reason' => !isset($players[$id]) ? 'observer expired'
                    : (isset($objectives[$key]) ? 'assignment changed' : 'objective resolved or invalidated')];
            }
        }
        return ['stage' => $stage, 'assignments' => $chosen, 'confirmed' => $confirmed,
            'urgent' => array_keys($urgentCells),
            'debug' => ['remainingSeconds' => $remaining, 'parallelHorizon' => round($horizon, 1),
                'players' => $players, 'changes' => $changes, 'options' => array_map(static fn (array $choices): array => array_map(
                    static fn (array $choice): array => array_intersect_key($choice, array_flip(
                        ['key', 'score', 'factors', 'travelSeconds', 'completionSeconds', 'urgent'])), $choices), $options),
                'durationMs' => (hrtime(true) - $started) / 1e6]];
    }

    private function bloodRushGroups(?int $first, array $state, array $graph): array
    {
        $blood = $state['bloodCell'];
        $rooms = $state['rooms'];
        $doors = (int) hexdec($state['geometry']['doors']);
        $wither = (int) hexdec($state['geometry']['witherDoors'] ?? '0');
        $ends = [];
        // A colored door identifies the rush path even while its far room is hidden.
        foreach (DungeonSplitPredictor::edges() as $edge => [$a, $b]) {
            $bit = 1 << $edge;
            if (($wither & $bit) !== 0) {
                $ends[] = $a;
                $ends[] = $b;
            } elseif (($doors & $bit) === 0 || ($a !== $blood && $b !== $blood)) {
                continue;
            }
            if (!isset($rooms[$a], $rooms[$b])) {
                $graph[$a][] = $b;
                $graph[$b][] = $a;
            }
        }
        $routes = $this->routes($first, $graph);
        if (isset($routes[$blood])) {
            $ends = [$blood];
        } else {
            foreach ($state['players'] as $player) {
                if ($player['cell'] !== null && in_array($player['class'], ['mage', 'archer', 'healer'], true)) {
                    $ends[] = $player['cell'];
                }
            }
        }
        $groups = [];
        foreach ($ends as $end) {
            foreach ($routes[$end] ?? [$end] as $cell) {
                $groups[$rooms[$cell]['group'] ?? $cell] = true;
            }
        }
        unset($groups[$rooms[$first]['group'] ?? $first]);
        unset($groups[$state['geometry']['entrance'] ?? null]);
        return $groups;
    }

    private function startBranch(int $entry, array $split, array $state): array
    {
        $members = 1 << $entry;
        $known = (int) hexdec($state['geometry']['revealed'] ?? '0');
        $groups = array_flip($split['groups'] ?? []);
        foreach ($state['rooms'] as $cell => $room) {
            $known |= 1 << $cell;
            if (isset($groups[$room['group'] ?? $cell])) {
                $members |= 1 << $cell;
            }
        }
        if (isset($split['origin'])) {
            $known |= 1 << $split['origin'];
        }
        return ['entry' => $entry, 'target' => $entry, 'members' => $members, 'outside' => $known & ~$members];
    }

    private function advanceBranch(array $branch, array $state, array $graph, int $otherClaims, array $progress): ?array
    {
        $rooms = $state['rooms'];
        $blocked = $branch['outside'] | $otherClaims | (int) hexdec($state['geometry']['blood'] ?? '0');
        $doors = (int) hexdec($state['geometry']['doors']);
        // Routing only connects revealed rooms. A split also owns the far side of each visible exit.
        foreach (DungeonSplitPredictor::edges() as $edge => [$a, $b]) {
            if (($doors & (1 << $edge)) !== 0 && (!isset($rooms[$a]) || !isset($rooms[$b]))) {
                $graph[$a][] = $b;
                $graph[$b][] = $a;
            }
        }
        $queue = [];
        $visited = $blocked;
        for ($cell = 0; $cell < 36; $cell++) {
            $bit = 1 << $cell;
            if (($branch['members'] & $bit) !== 0 && ($visited & $bit) === 0) {
                $queue[] = $cell;
                $visited |= $bit;
            }
        }
        $toClear = $backtrack = [];
        for ($i = 0; $i < count($queue); $i++) {
            $cell = $queue[$i];
            $room = $rooms[$cell] ?? null;
            if (in_array($room['type'] ?? null, ['blood', 'entrance'], true)) {
                continue;
            }
            $group = $room['group'] ?? $cell;
            if (($room['type'] ?? null) !== 'fairy') {
                if (!isset($progress[$group]['cleared'])) {
                    $toClear[$cell] = true;
                } elseif (!isset($progress[$group]['secretsDone'])) {
                    $backtrack[$cell] = true;
                }
            }
            if (!in_array($room['type'] ?? null, ['standard', 'fairy'], true)) {
                continue;
            }
            foreach ($graph[$cell] as $next) {
                $bit = 1 << $next;
                if (($visited & $bit) === 0) {
                    $visited |= $bit;
                    $branch['members'] |= $bit;
                    $queue[] = $next;
                }
            }
        }
        $targets = $toClear ?: $backtrack;
        if ($targets === []) {
            return null;
        }
        if (!isset($targets[$branch['target']])) {
            $branch['target'] = array_key_first($targets);
        }
        return $branch;
    }

    private function objectives(array $rooms, array $splits): array
    {
        $result = $groupCoverage = [];
        foreach ($splits as $split) {
            $cell = $split['cell'];
            $size = (float) ($split['expectedRooms'] ?? 2);
            $result['split:' . $cell] = $this->objective('split', $cell, $size >= 4 ? 'large' : 'small',
                9 * $size, 'region:' . ($split['region'] ?? $cell), $split['reason'] ?? 'Unexplored space',
                $split['origin'] ?? null, $size, $split['confidence'] ?? 0.3, $split['confirmed'] ?? false);
            foreach ($split['groups'] ?? [] as $group) {
                $groupCoverage[$group] = 'region:' . $split['region'];
            }
        }
        foreach ($rooms as $cell => $room) {
            $group = $room['group'] ?? $cell;
            $type = $room['type'];
            if (in_array($type, ['blood', 'fairy', 'entrance'], true)) {
                continue;
            }
            $uncleared = !($room['clear'] ?? false);
            $name = $room['name'] ?? '';
            $remaining = ($room['total'] ?? 0) - ($room['found'] ?? 0);
            if ($uncleared && $type === 'puzzle') {
                $seconds = $this->puzzleSeconds[strtolower($name)] ?? 22;
                $result['puzzle:' . $group] = $this->objective('puzzle', $group, $seconds >= 30 ? 'long' : 'puzzle',
                    $seconds, 'room:' . $group, $name === '' ? 'Unfinished puzzle' : $name);
            } elseif ($uncleared && $type === 'trap') {
                $result['trap:' . $group] = $this->objective('trap', $group, 'trap', 20, 'room:' . $group, 'Unfinished trap');
            } elseif ($uncleared) {
                $result['clear:' . $group] = $this->objective('clear', $group, 'clear', 12,
                    $groupCoverage[$group] ?? 'room:' . $group, 'Uncleared room');
            } elseif ($remaining > 0 && !self::secretsDone($room)) {
                $result['secrets:' . $group] = $this->objective('secrets', $group, 'secrets', 5 * $remaining,
                    'room:' . $group, "$remaining remaining secrets");
            }
        }
        return $result;
    }

    private function objective(string $kind, int $cell, string $weight, float $seconds, string $reservation,
        string $reason, ?int $origin = null, float $size = 0, float $confidence = 1, bool $confirmed = true): array
    {
        return compact('kind', 'cell', 'weight', 'seconds', 'reservation', 'reason', 'origin', 'size', 'confidence', 'confirmed');
    }

    private function assignment(array $objective, float $score, array $route, string $status): array
    {
        $kind = $objective['kind'];
        $state = match ($kind) {
            'split' => 'SPLIT_EXPLORATION', 'clear' => 'ROOM_CLEARING', 'secrets' => 'SECRET_COLLECTION',
            'puzzle' => 'PUZZLE_COMPLETION', 'trap' => 'TRAP_COMPLETION',
        };
        return ['key' => $kind . ':' . $objective['cell'], 'state' => $state, 'status' => $status,
            'cell' => $objective['cell'], 'route' => $route, 'score' => round($score, 1),
            'reservation' => $objective['reservation'], 'reason' => $objective['reason'],
            'size' => $objective['size'], 'confidence' => $objective['confidence']];
    }

    private function duty(string $state, ?int $cell): array
    {
        return ['state' => $state, 'cell' => $cell, 'status' => 'active', 'route' => []];
    }

    private static function secretsDone(array $room): bool
    {
        return ($room['complete'] ?? false) || ($room['total'] ?? null) === 0
            || (isset($room['total'], $room['found']) && $room['found'] >= $room['total']);
    }

    private function knownBranches(array $rooms, array $graph): array
    {
        $pending = array_filter($rooms, static fn (array $room): bool =>
            $room['type'] === 'standard' && !($room['clear'] ?? false));
        $branches = [];
        foreach (array_keys($pending) as $start) {
            if (!isset($pending[$start])) {
                continue;
            }
            $queue = [$start];
            $groups = [];
            $exits = [];
            for ($index = 0; $index < count($queue); $index++) {
                $cell = $queue[$index];
                $groups[$rooms[$cell]['group'] ?? $cell] = true;
                unset($pending[$cell]);
                foreach ($graph[$cell] as $neighbor) {
                    if (isset($pending[$neighbor]) && !in_array($neighbor, $queue, true)) {
                        $queue[] = $neighbor;
                    } elseif (!in_array($neighbor, $queue, true) && ($rooms[$neighbor]['clear'] ?? false)) {
                        $exits[$cell] = $neighbor;
                    }
                }
            }
            $exitGroups = array_unique(array_map(static fn (int $cell): int => $rooms[$cell]['group'] ?? $cell, $exits));
            if (count($groups) < 2 || count($exitGroups) !== 1) {
                continue;
            }
            ksort($exits);
            $cell = array_key_first($exits);
            $branches[] = ['cell' => $cell, 'origin' => $exits[$cell], 'expectedRooms' => count($groups),
                'region' => 'known:' . min($queue), 'groups' => array_keys($groups), 'confidence' => 1,
                'reason' => 'Connected uncleared rooms', 'confirmed' => true];
        }
        return $branches;
    }

    public function graph(array $geometry, array $rooms): array
    {
        $graph = array_fill(0, 36, []);
        $doors = (int) hexdec($geometry['doors']);
        foreach (DungeonSplitPredictor::edges() as $edge => [$a, $b]) {
            if (!isset($rooms[$a], $rooms[$b])) {
                continue;
            }
            if (($doors & (1 << $edge)) !== 0 || ($rooms[$a]['group'] ?? $a) === ($rooms[$b]['group'] ?? $b)) {
                $graph[$a][] = $b;
                $graph[$b][] = $a;
            }
        }
        return $graph;
    }

    private function routes(?int $start, array $graph): array
    {
        if ($start === null) {
            return [];
        }
        $routes = [$start => [$start]];
        $queue = [$start];
        for ($index = 0; $index < count($queue); $index++) {
            $cell = $queue[$index];
            foreach ($graph[$cell] as $next) {
                if (!isset($routes[$next])) {
                    $routes[$next] = [...$routes[$cell], $next];
                    $queue[] = $next;
                }
            }
        }
        return $routes;
    }

    private static function distance(int $from, int $to): int
    {
        return abs($from % 6 - $to % 6) + abs(intdiv($from, 6) - intdiv($to, 6));
    }
}
