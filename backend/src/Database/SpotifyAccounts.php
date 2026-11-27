<?php

declare(strict_types=1);

namespace Jonesmod\Database;

use Jonesmod\Models\AuthenticatedPlayer;

final readonly class SpotifyAccounts
{
    public function __construct(private Queries $db)
    {
    }

    public function startLink(AuthenticatedPlayer $player): string
    {
        $state = bin2hex(random_bytes(32));
        $this->db->run(
            'UPDATE players SET oauth_hash = ?, oauth_expires_at = ?, oauth_claimed = FALSE
             WHERE uuid = ? AND session_hash = ?',
            [hash('sha256', $state), time() + 600, $player->uuid, $player->sessionHash],
        );

        return $state;
    }

    public function claimLink(string $hash): bool
    {
        return $this->db->run(
            'UPDATE players SET oauth_claimed = TRUE WHERE oauth_hash = ? AND oauth_expires_at > ?
             AND session_expires_at > ? AND oauth_claimed = FALSE',
            [$hash, time(), time()],
        )->rowCount() === 1;
    }

    public function finishLink(string $hash, string $access, string $refresh, int $expires): bool
    {
        return $this->db->run(
            'UPDATE players SET oauth_hash = NULL, access_token = ?, refresh_token = ?, token_expires_at = ?,
                 track_id = NULL, activity_expires_at = 0, next_poll_at = 0, poll_ticket = NULL
             WHERE oauth_hash = ? AND oauth_expires_at > ? AND oauth_claimed = TRUE AND session_expires_at > ?',
            [$access, $refresh, $expires, $hash, time(), time()],
        )->rowCount() === 1;
    }

    public function isLinked(AuthenticatedPlayer $player): bool
    {
        return $this->db->run(
            'SELECT 1 FROM players WHERE uuid = ? AND session_hash = ? AND refresh_token IS NOT NULL',
            [$player->uuid, $player->sessionHash],
        )->fetchColumn() !== false;
    }

    public function disconnect(AuthenticatedPlayer $player): void
    {
        $this->db->run(
            'UPDATE players SET oauth_hash = NULL, access_token = NULL, refresh_token = NULL, token_expires_at = 0,
                 track_id = NULL, activity_expires_at = 0, next_poll_at = 0, poll_ticket = NULL, server_scope = NULL
             WHERE uuid = ? AND session_hash = ?',
            [$player->uuid, $player->sessionHash],
        );
    }
}
