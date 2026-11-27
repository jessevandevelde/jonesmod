<?php

declare(strict_types=1);

namespace Jonesmod\Database;

use Jonesmod\Models\AuthenticatedPlayer;
use Jonesmod\Models\SpotifyTokens;
use Jonesmod\Models\Track;

final readonly class ActivityStore
{
    public function __construct(private Queries $db)
    {
    }

    public function stop(AuthenticatedPlayer $player): void
    {
        $this->db->run(
            'UPDATE players SET server_scope = NULL, track_id = NULL, activity_expires_at = 0, poll_ticket = NULL
             WHERE uuid = ? AND session_hash = ?',
            [$player->uuid, $player->sessionHash],
        );
    }

    public function reserve(AuthenticatedPlayer $player, string $ticket): ?array
    {
        $now = time();
        $updated = $this->db->run(
            'UPDATE players SET poll_ticket = ?, next_poll_at = ?
             WHERE uuid = ? AND session_hash = ? AND session_expires_at > ?
             AND next_poll_at <= ? AND refresh_token IS NOT NULL',
            [$ticket, $now + 12, $player->uuid, $player->sessionHash, $now, $now],
        );
        if ($updated->rowCount() !== 1) {
            return null;
        }

        $account = $this->db->run(
            'SELECT access_token, refresh_token, token_expires_at
             FROM players WHERE uuid = ? AND poll_ticket = ?',
            [$player->uuid, $ticket],
        )->fetch();

        return $account ?: null;
    }

    public function saveTokens(string $uuid, string $previousRefresh, SpotifyTokens $encryptedTokens): void
    {
        $this->db->run(
            'UPDATE players SET access_token = ?, refresh_token = ?, token_expires_at = ?
             WHERE uuid = ? AND refresh_token = ?',
            [$encryptedTokens->access, $encryptedTokens->refresh, $encryptedTokens->expiresAt, $uuid, $previousRefresh],
        );
    }

    public function invalidateTokens(string $uuid, string $previousRefresh): void
    {
        $this->db->run(
            'UPDATE players SET access_token = NULL, refresh_token = NULL, token_expires_at = 0,
                 track_id = NULL, activity_expires_at = 0, server_scope = NULL, poll_ticket = NULL
             WHERE uuid = ? AND refresh_token = ?',
            [$uuid, $previousRefresh],
        );
    }

    public function publish(string $uuid, string $scope, string $ticket, ?Track $track): void
    {
        if ($track !== null) {
            $this->db->run(
                'INSERT INTO tracks (id, title, artist, artwork_url, expires_at) VALUES (?, ?, ?, ?, ?)
                 ON DUPLICATE KEY UPDATE title = VALUES(title), artist = VALUES(artist),
                     artwork_url = VALUES(artwork_url), expires_at = VALUES(expires_at)',
                [$track->id, $track->title, $track->artist, $track->artwork, time() + 3600],
            );
        }

        $this->db->run(
            'UPDATE players SET server_scope = ?, track_id = ?, activity_expires_at = ?, poll_ticket = NULL
             WHERE uuid = ? AND poll_ticket = ?',
            [$scope, $track?->id, $track === null ? 0 : time() + 28, $uuid, $ticket],
        );
    }

    public function visible(string $scope, array $uuids): array
    {
        if ($uuids === []) {
            return [];
        }

        $placeholders = implode(', ', array_fill(0, count($uuids), '?'));
        $now = time();
        return $this->db->run(
            "SELECT p.uuid, t.id, t.title, t.artist, t.artwork_url AS artwork, p.activity_expires_at - ? AS ttl
             FROM players p JOIN tracks t ON t.id = p.track_id
             WHERE p.server_scope = ? AND p.activity_expires_at > ? AND t.expires_at > ?
                 AND p.uuid IN ($placeholders)",
            [$now, $scope, $now, $now, ...$uuids],
        )->fetchAll();
    }
}
