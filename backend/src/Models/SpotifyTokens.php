<?php

declare(strict_types=1);

namespace Jonesmod\Models;

final readonly class SpotifyTokens
{
    public function __construct(public string $access, public string $refresh, public int $expiresAt)
    {
    }

    public static function fromResponse(array $data, ?string $previousRefresh = null): ?self
    {
        $access = $data['access_token'] ?? null;
        $refresh = $data['refresh_token'] ?? $previousRefresh;
        $lifetime = $data['expires_in'] ?? null;
        if (
            !is_string($access) || $access === '' || strlen($access) > 4000
            || !is_string($refresh) || $refresh === '' || strlen($refresh) > 4000
            || !is_int($lifetime) || $lifetime < 1 || $lifetime > 86400
        ) {
            return null;
        }

        return new self($access, $refresh, time() + $lifetime);
    }
}
