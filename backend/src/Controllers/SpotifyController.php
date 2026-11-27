<?php

declare(strict_types=1);

namespace Jonesmod\Controllers;

use Jonesmod\Database\SpotifyAccounts;
use Jonesmod\Http\ApiError;
use Jonesmod\Http\Request;
use Jonesmod\Models\AuthenticatedPlayer;
use Jonesmod\Models\SpotifyTokens;
use Jonesmod\Services\SpotifyClient;
use Jonesmod\Services\TokenVault;

final readonly class SpotifyController
{
    public function __construct(
        private SpotifyAccounts $accounts,
        private SpotifyClient $spotify,
        private TokenVault $vault,
    ) {
    }

    public function connect(AuthenticatedPlayer $player): array
    {
        Request::requireEmptyObject();

        $state = $this->accounts->startLink($player);
        return ['url' => $this->spotify->authorizeUrl($state)];
    }

    public function callback(): array
    {
        $state = Request::hex($_GET['state'] ?? null, 64);
        $hash = hash('sha256', $state);
        if (!$this->accounts->claimLink($hash)) {
            throw new ApiError(400, 'invalid_or_expired_oauth_state');
        }

        if (($_GET['error'] ?? null) === 'access_denied') {
            throw new ApiError(400, 'spotify_authorization_denied');
        }

        $code = $_GET['code'] ?? null;
        if (!is_string($code) || strlen($code) < 1 || strlen($code) > 4096) {
            throw new ApiError(400, 'invalid_oauth_code');
        }

        $response = $this->spotify->exchange($code);
        $tokens = SpotifyTokens::fromResponse($response->data);
        if ($response->status !== 200 || $tokens === null) {
            throw new ApiError(502, 'spotify_authorization_failed');
        }

        if (!$this->accounts->finishLink(
            $hash,
            $this->vault->encrypt($tokens->access),
            $this->vault->encrypt($tokens->refresh),
            $tokens->expiresAt,
        )) {
            throw new ApiError(409, 'spotify_link_superseded');
        }

        return ['message' => 'Spotify linked. Return to Minecraft and turn on Sharing in jonesmod settings.'];
    }

    public function connection(AuthenticatedPlayer $player): array
    {
        return ['linked' => $this->accounts->isLinked($player)];
    }

    public function disconnect(AuthenticatedPlayer $player): array
    {
        $this->accounts->disconnect($player);
        return ['linked' => false];
    }
}
