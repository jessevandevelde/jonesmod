<?php

declare(strict_types=1);

namespace Jonesmod\Models;

final readonly class AuthenticatedPlayer
{
    public function __construct(public string $uuid, public string $sessionHash)
    {
    }
}
