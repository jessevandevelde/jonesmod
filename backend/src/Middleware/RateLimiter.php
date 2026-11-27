<?php

declare(strict_types=1);

namespace Jonesmod\Middleware;

use Jonesmod\Database\Queries;
use Jonesmod\Http\ApiError;

final readonly class RateLimiter
{
    public function __construct(private Queries $db)
    {
    }

    public function check(string $bucket, int $maximum, int $seconds): void
    {
        $now = time();
        $end = (intdiv($now, $seconds) + 1) * $seconds;
        $key = hash('sha256', $bucket);
        $this->db->run(
            'INSERT INTO rate_limits (bucket, window_end, hits) VALUES (?, ?, 1)
                ON DUPLICATE KEY UPDATE hits = hits + 1',
            [$key, $end],
        );
        $hits = $this->db->run(
            'SELECT hits FROM rate_limits WHERE bucket = ? AND window_end = ?',
            [$key, $end],
        )->fetchColumn();

        if ($hits > $maximum) {
            throw new ApiError(429, 'rate_limited', $end - $now);
        }
    }
}
