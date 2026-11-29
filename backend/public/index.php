<?php

declare(strict_types=1);

use Jonesmod\Config;
use Jonesmod\Controllers\ActivityController;
use Jonesmod\Controllers\DungeonClearController;
use Jonesmod\Controllers\DungeonRoomController;
use Jonesmod\Controllers\MinecraftController;
use Jonesmod\Controllers\SpotifyController;
use Jonesmod\Database\ActivityStore;
use Jonesmod\Database\Expiry;
use Jonesmod\Database\MinecraftSessions;
use Jonesmod\Database\Queries;
use Jonesmod\Database\SpotifyAccounts;
use Jonesmod\Http\ApiError;
use Jonesmod\Http\Request;
use Jonesmod\Http\Upstream;
use Jonesmod\Middleware\MinecraftAuth;
use Jonesmod\Middleware\RateLimiter;
use Jonesmod\Services\DungeonRoomPredictor;
use Jonesmod\Services\DungeonSplitPredictor;
use Jonesmod\Services\Playback;
use Jonesmod\Services\SpotifyClient;
use Jonesmod\Services\TokenVault;

$backendRoot = getenv('JONESMOD_BACKEND_ROOT') ?: dirname(__DIR__);
require $backendRoot . '/bootstrap.php';

ini_set('display_errors', '0');
header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');
header('X-Content-Type-Options: nosniff');
header('Referrer-Policy: no-referrer');

try {
    $config = new Config($backendRoot . '/.env');
    $basePath = parse_url($config->appUrl(), PHP_URL_PATH) ?? '';
    $path = parse_url($_SERVER['REQUEST_URI'] ?? '/', PHP_URL_PATH);
    $route = is_string($path) && str_starts_with($path, $basePath . '/') ? substr($path, strlen($basePath)) : '';
    $method = $_SERVER['REQUEST_METHOD'] ?? '';
    $db = new Queries($config->connect());
    $http = new Upstream();
    $sessions = new MinecraftSessions($db);
    $limits = new RateLimiter($db);
    $auth = new MinecraftAuth($sessions, $limits);
    $minecraft = new MinecraftController($sessions, $http);
    $spotify = new SpotifyClient($config, $http, $db);
    $vault = new TokenVault($config->get('TOKEN_KEY'));
    $accounts = new SpotifyAccounts($db);
    $links = new SpotifyController($accounts, $spotify, $vault);
    $store = new ActivityStore($db);
    $activity = new ActivityController($store, $accounts, new Playback($store, $spotify, $vault));

    $ip = Request::clientIp();
    $limits->check('ip:' . $ip, 240, 60);
    if (in_array($route, ['/v1/minecraft/challenge', '/v1/minecraft/verify', '/v1/spotify/callback'], true)) {
        $limits->check('auth:' . $ip, 30, 60);
    }

    if (random_int(1, 100) === 1) {
        (new Expiry($db))->clean();
    }

    $data = match ($method . ' ' . $route) {
        'POST /v1/minecraft/challenge' => $minecraft->challenge(),
        'POST /v1/minecraft/verify' => $minecraft->verify(),
        'POST /v1/spotify/connect' => $links->connect($auth->requirePlayer()),
        'GET /v1/spotify/callback' => $links->callback(),
        'GET /v1/spotify/connection' => $links->connection($auth->requirePlayer()),
        'DELETE /v1/spotify/connection' => $links->disconnect($auth->requirePlayer()),
        'POST /v1/activity' => $activity->sync($auth->requirePlayer()),
        'DELETE /v1/activity' => $activity->stop($auth->requirePlayer()),
        'POST /v1/dungeon/rooms' => (static function () use ($auth, $db): array {
            $auth->requirePlayer();
            return (new DungeonRoomController($db))->sync();
        })(),
        'POST /v1/dungeon/predict' => (static function () use ($auth): array {
            $auth->requirePlayer();
            return (new DungeonRoomPredictor())->predict(Request::json()['observed'] ?? null);
        })(),
        'POST /v1/dungeon/clear' => (new DungeonClearController($db))->sync($auth->requirePlayer('dungeon_clear')),
        'POST /v1/dungeon/splits' => (static function () use ($auth): array {
            $auth->requirePlayer('dungeon_splits');
            return (new DungeonSplitPredictor())->predict(Request::json());
        })(),
        default => throw new ApiError(404, 'not_found'),
    };

    echo json_encode($data, JSON_THROW_ON_ERROR | JSON_INVALID_UTF8_SUBSTITUTE);
} catch (ApiError $error) {
    http_response_code($error->status);
    if ($error->retryAfter > 0) {
        header('Retry-After: ' . $error->retryAfter);
    }

    echo json_encode(['error' => $error->getMessage()]);
} catch (Throwable $error) {
    error_log('jonesmod backend error (' . $error::class . ') at ' . basename($error->getFile())
        . ':' . $error->getLine());
    http_response_code(500);
    echo '{"error":"internal_error"}';
}
