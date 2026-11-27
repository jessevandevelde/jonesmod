<?php

declare(strict_types=1);

namespace Jonesmod\Http;

final readonly class UpstreamResponse
{
    public function __construct(public int $status, public array $headers, public array $data)
    {
    }
}
