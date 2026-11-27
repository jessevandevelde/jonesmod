<?php

declare(strict_types=1);

namespace Jonesmod\Services;

use Jonesmod\Config;
use Jonesmod\Database\Queries;
use Jonesmod\Http\ApiError;
use Jonesmod\Http\Upstream;
use Jonesmod\Http\UpstreamResponse;

final readonly class SpotifyClient
{
    private const ACCOUNTS = 'https://accounts.spotify.com';
    private const CURRENTLY_PLAYING = 'https://api.spotify.com/v1/me/player/currently-playing';

    public function __construct(private Config $config, private Upstream $http, private Queries $db)
    {
    }

    public function authorizeUrl(string $state): string
    {
        return self::ACCOUNTS . '/authorize?' . http_build_query([
            'response_type' => 'code',
            'show_dialog' => 'true',
            'client_id' => $this->config->get('SPOTIFY_CLIENT_ID'),
            'scope' => 'user-read-currently-playing',
            'redirect_uri' => $this->redirectUri(),
            'state' => $state,
        ], encoding_type: PHP_QUERY_RFC3986);
    }

    public function exchange(string $code): UpstreamResponse
    {
        return $this->token([
            'grant_type' => 'authorization_code',
            'code' => $code,
            'redirect_uri' => $this->redirectUri(),
        ]);
    }

    public function refresh(string $refreshToken): UpstreamResponse
    {
        return $this->token(['grant_type' => 'refresh_token', 'refresh_token' => $refreshToken]);
    }

    public function currentlyPlaying(string $accessToken): UpstreamResponse
    {
        $this->checkBackoff();
        $response = $this->http->request(self::CURRENTLY_PLAYING, ['Authorization: Bearer ' . $accessToken]);
        $this->handleRateLimit($response);

        return $response;
    }

    private function redirectUri(): string
    {
        return $this->config->appUrl() . '/v1/spotify/callback';
    }

    private function token(array $form): UpstreamResponse
    {
        $this->checkBackoff();
        $credentials = $this->config->get('SPOTIFY_CLIENT_ID') . ':' . $this->config->get('SPOTIFY_CLIENT_SECRET');
        $response = $this->http->request(self::ACCOUNTS . '/api/token', [
            'Authorization: Basic ' . base64_encode($credentials),
            'Content-Type: application/x-www-form-urlencoded',
        ], $form);
        $this->handleRateLimit($response);

        return $response;
    }

    private function checkBackoff(): void
    {
        $until = (int) $this->db->run(
            "SELECT blocked_until FROM service_limits WHERE service = 'spotify'",
        )->fetchColumn();

        if ($until > time()) {
            throw new ApiError(503, 'spotify_backoff', $until - time());
        }
    }

    private function handleRateLimit(UpstreamResponse $response): void
    {
        if ($response->status !== 429) {
            return;
        }

        $quotaExceeded = ($response->data['error']['reason'] ?? '') === 'QUOTA_EXCEEDED';
        $retry = max(1, (int) ($response->headers['retry-after'] ?? ($quotaExceeded ? 900 : 60)));
        $this->db->run(
            "INSERT INTO service_limits (service, blocked_until) VALUES ('spotify', ?)
             ON DUPLICATE KEY UPDATE blocked_until = GREATEST(blocked_until, VALUES(blocked_until))",
            [time() + $retry],
        );

        throw new ApiError(503, 'spotify_backoff', $retry);
    }
}
