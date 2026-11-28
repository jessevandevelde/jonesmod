<?php

declare(strict_types=1);

namespace Jonesmod\Database;

final readonly class Expiry
{
    public function __construct(private Queries $db)
    {
    }

    public function clean(): void
    {
        $now = time();
        $this->db->run('DELETE FROM minecraft_challenges WHERE expires_at <= ?', [$now]);
        $this->db->run('DELETE FROM rate_limits WHERE window_end <= ?', [$now]);
        $this->db->run('DELETE FROM service_limits WHERE blocked_until <= ?', [$now]);
        $this->db->run('DELETE FROM tracks WHERE expires_at <= ?', [$now]);
        $this->db->run('DELETE FROM dungeon_rooms WHERE expires_at <= ?', [$now]);
        $this->db->run('DELETE FROM dungeon_runs WHERE expires_at <= ?', [$now]);
        $this->db->run(
            'UPDATE players SET track_id = NULL, server_scope = NULL, activity_expires_at = 0
             WHERE activity_expires_at BETWEEN 1 AND ?',
            [$now],
        );
        $this->db->run('UPDATE players SET oauth_hash = NULL WHERE oauth_hash IS NOT NULL AND oauth_expires_at <= ?', [
            $now,
        ]);
        $this->db->run(
            'DELETE FROM players WHERE session_expires_at <= ? AND refresh_token IS NULL',
            [$now],
        );
    }
}
