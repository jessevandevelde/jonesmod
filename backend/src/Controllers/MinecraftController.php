<?php

declare(strict_types=1);

namespace Jonesmod\Controllers;

use Jonesmod\Database\MinecraftSessions;
use Jonesmod\Http\ApiError;
use Jonesmod\Http\Request;
use Jonesmod\Http\Upstream;

final readonly class MinecraftController
{
    public function __construct(private MinecraftSessions $sessions, private Upstream $http)
    {
    }

    public function challenge(): array
    {
        Request::requireEmptyObject();

        return ['challenge' => $this->sessions->issueChallenge()];
    }

    public function verify(): array
    {
        $input = Request::json();
        $challenge = Request::hex($input['challenge'] ?? null, 40);
        $username = $input['username'] ?? null;
        if (!is_string($username) || !preg_match('/^[A-Za-z0-9_]{1,16}$/D', $username)) {
            throw new ApiError(400, 'invalid_minecraft_username');
        }

        if (!$this->sessions->consumeChallenge($challenge)) {
            throw new ApiError(401, 'invalid_or_expired_challenge');
        }

        $query = http_build_query(['username' => $username, 'serverId' => $challenge]);
        $profile = $this->http->request('https://sessionserver.mojang.com/session/minecraft/hasJoined?' . $query);
        if ($profile->status >= 500 || $profile->status === 429) {
            throw new ApiError(503, 'minecraft_session_service_unavailable');
        }

        $id = $profile->data['id'] ?? '';
        $name = $profile->data['name'] ?? '';
        if (
            $profile->status !== 200
            || !is_string($id)
            || !preg_match('/^[a-f0-9]{32}$/D', $id)
            || !is_string($name)
            || strcasecmp($name, $username) !== 0
        ) {
            throw new ApiError(401, 'minecraft_account_unverified');
        }

        return ['token' => $this->sessions->issueSession($id)];
    }
}
