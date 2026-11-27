<?php

declare(strict_types=1);

namespace Jonesmod\Http;

use RuntimeException;

final class ApiError extends RuntimeException
{
    public function __construct(public readonly int $status, string $message, public readonly int $retryAfter = 0)
    {
        parent::__construct($message);
    }
}
