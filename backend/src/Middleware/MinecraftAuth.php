<?php

declare(strict_types=1);

namespace Jonesmod\Middleware;

use Jonesmod\Database\MinecraftSessions;
use Jonesmod\Http\ApiError;
use Jonesmod\Models\AuthenticatedPlayer;

final readonly class MinecraftAuth
{
    public function __construct(private MinecraftSessions $sessions, private RateLimiter $limits)
    {
    }

    public function requirePlayer(string $bucket = 'player'): AuthenticatedPlayer
    {
        $authorization = $_SERVER['HTTP_AUTHORIZATION'] ?? $_SERVER['REDIRECT_HTTP_AUTHORIZATION'] ?? '';
        if (!preg_match('/^Bearer ([a-f0-9]{64})$/D', $authorization, $matches)) {
            throw new ApiError(401, 'minecraft_session_required');
        }

        $hash = hash('sha256', $matches[1]);
        $uuid = $this->sessions->find($hash);
        if ($uuid === null) {
            throw new ApiError(401, 'minecraft_session_expired');
        }

        $this->limits->check($bucket . ':' . $uuid, 30, 60);

        return new AuthenticatedPlayer($uuid, $hash);
    }
}
