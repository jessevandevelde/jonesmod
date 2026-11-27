<?php

declare(strict_types=1);

namespace Jonesmod\Controllers;

use Jonesmod\Database\ActivityStore;
use Jonesmod\Database\SpotifyAccounts;
use Jonesmod\Http\ApiError;
use Jonesmod\Http\Request;
use Jonesmod\Models\AuthenticatedPlayer;
use Jonesmod\Services\Playback;

final readonly class ActivityController
{
    public function __construct(
        private ActivityStore $activity,
        private SpotifyAccounts $accounts,
        private Playback $playback,
    ) {
    }

    public function sync(AuthenticatedPlayer $player): array
    {
        $data = Request::json();
        $sharing = $data['sharing'] ?? null;
        $nearby = $data['nearby'] ?? null;
        if (!is_bool($sharing) || !is_array($nearby) || !array_is_list($nearby) || count($nearby) > 32) {
            throw new ApiError(400, 'invalid_activity_request');
        }

        $scope = Request::hex($data['scope'] ?? null, 64);
        $uuids = [];
        foreach ($nearby as $value) {
            $uuid = Request::hex($value, 32);
            if ($uuid !== $player->uuid) {
                $uuids[$uuid] = $uuid;
            }
        }

        $status = null;
        if ($sharing) {
            $status = $this->playback->update($player, $scope);
            $uuids[$player->uuid] = $player->uuid;
        } else {
            $this->activity->stop($player);
        }

        return [
            'linked' => $this->accounts->isLinked($player),
            'status' => $status,
            'tracks' => $this->activity->visible($scope, array_values($uuids)),
        ];
    }

    public function stop(AuthenticatedPlayer $player): array
    {
        $this->activity->stop($player);
        return ['sharing' => false];
    }
}
