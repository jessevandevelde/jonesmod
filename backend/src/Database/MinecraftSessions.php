<?php

declare(strict_types=1);

namespace Jonesmod\Database;

final readonly class MinecraftSessions
{
    public function __construct(private Queries $db)
    {
    }

    public function issueChallenge(): string
    {
        $challenge = bin2hex(random_bytes(20));
        $this->db->run(
            'INSERT INTO minecraft_challenges (challenge_hash, expires_at) VALUES (?, ?)',
            [hash('sha256', $challenge), time() + 90],
        );

        return $challenge;
    }

    public function consumeChallenge(string $challenge): bool
    {
        return $this->db->run(
            'DELETE FROM minecraft_challenges WHERE challenge_hash = ? AND expires_at > ?',
            [hash('sha256', $challenge), time()],
        )->rowCount() === 1;
    }

    public function issueSession(string $uuid): string
    {
        $token = bin2hex(random_bytes(32));
        $this->db->run(
            'INSERT INTO players (uuid, session_hash, session_expires_at) VALUES (?, ?, ?)
             ON DUPLICATE KEY UPDATE session_hash = VALUES(session_hash),
                 session_expires_at = VALUES(session_expires_at),
                 oauth_hash = NULL, track_id = NULL, server_scope = NULL, activity_expires_at = 0, poll_ticket = NULL',
            [$uuid, hash('sha256', $token), time() + 43200],
        );

        return $token;
    }

    public function find(string $sessionHash): ?string
    {
        $uuid = $this->db->run(
            'SELECT uuid FROM players WHERE session_hash = ? AND session_expires_at > ?',
            [$sessionHash, time()],
        )->fetchColumn();

        return $uuid === false ? null : $uuid;
    }
}
