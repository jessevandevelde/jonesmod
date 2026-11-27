<?php

declare(strict_types=1);

namespace Jonesmod\Services;

use Jonesmod\Database\ActivityStore;
use Jonesmod\Http\ApiError;
use Jonesmod\Models\AuthenticatedPlayer;
use Jonesmod\Models\SpotifyTokens;
use Jonesmod\Models\Track;

final readonly class Playback
{
    public function __construct(
        private ActivityStore $activity,
        private SpotifyClient $spotify,
        private TokenVault $vault,
    ) {
    }

    public function update(AuthenticatedPlayer $player, string $scope): ?string
    {
        $ticket = bin2hex(random_bytes(16));
        $account = $this->activity->reserve($player, $ticket);
        if ($account === null) {
            return null;
        }

        try {
            return $this->poll($player, $scope, $ticket, $account);
        } catch (ApiError $error) {
            return $error->getMessage();
        }
    }

    private function poll(AuthenticatedPlayer $player, string $scope, string $ticket, array $account): ?string
    {
        $token = (int) $account['token_expires_at'] > time() + 30
            ? $this->vault->decrypt($account['access_token'])
            : $this->refresh($player->uuid, $account['refresh_token']);
        if ($token === null) {
            return 'spotify_reconnect_required';
        }

        $response = $this->spotify->currentlyPlaying($token);
        if ($response->status === 401 && (int) $account['token_expires_at'] > time() + 30) {
            $token = $this->refresh($player->uuid, $account['refresh_token']);
            if ($token === null) {
                return 'spotify_reconnect_required';
            }

            $response = $this->spotify->currentlyPlaying($token);
        }

        switch ($response->status) {
            case 200:
                $this->activity->publish($player->uuid, $scope, $ticket, Track::fromPlayback($response->data));
                return null;
            case 204:
                $this->activity->publish($player->uuid, $scope, $ticket, null);
                return null;
            case 403:
                $this->activity->publish($player->uuid, $scope, $ticket, null);
                return 'spotify_access_denied';
            default:
                return 'spotify_unavailable';
        }
    }

    private function refresh(string $uuid, string $encryptedRefresh): ?string
    {
        $previousRefresh = $this->vault->decrypt($encryptedRefresh);
        $response = $this->spotify->refresh($previousRefresh);
        if ($response->status === 400 && ($response->data['error'] ?? '') === 'invalid_grant') {
            $this->activity->invalidateTokens($uuid, $encryptedRefresh);
            return null;
        }

        $tokens = SpotifyTokens::fromResponse($response->data, $previousRefresh);
        if ($response->status !== 200 || $tokens === null) {
            throw new ApiError(503, 'spotify_unavailable');
        }

        $this->activity->saveTokens($uuid, $encryptedRefresh, new SpotifyTokens(
            $this->vault->encrypt($tokens->access),
            $this->vault->encrypt($tokens->refresh),
            $tokens->expiresAt,
        ));

        return $tokens->access;
    }
}
