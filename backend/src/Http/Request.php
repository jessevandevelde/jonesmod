<?php

declare(strict_types=1);

namespace Jonesmod\Http;

use JsonException;

final class Request
{
    public static function clientIp(): string
    {
        if (getenv('JONESMOD_TRUST_VERCEL_PROXY') === '1') {
            $forwardedIp = $_SERVER['HTTP_X_VERCEL_FORWARDED_FOR'] ?? '';
            if (filter_var($forwardedIp, FILTER_VALIDATE_IP) !== false) {
                return $forwardedIp;
            }
        }

        return $_SERVER['REMOTE_ADDR'] ?? 'unknown';
    }

    public static function json(): array
    {
        $type = strtolower(trim(explode(';', $_SERVER['CONTENT_TYPE'] ?? '')[0]));
        if ($type !== 'application/json') {
            throw new ApiError(415, 'expected_json');
        }

        $body = file_get_contents('php://input', length: 8193);
        if ($body === false) {
            throw new ApiError(400, 'invalid_body');
        }

        if (strlen($body) > 8192) {
            throw new ApiError(413, 'body_too_large');
        }

        try {
            $data = json_decode($body, true, 8, JSON_THROW_ON_ERROR);
        } catch (JsonException) {
            throw new ApiError(400, 'invalid_json');
        }

        if (!is_array($data) || !str_starts_with(ltrim($body), '{')) {
            throw new ApiError(400, 'expected_object');
        }

        return $data;
    }

    public static function requireEmptyObject(): void
    {
        if (self::json() !== []) {
            throw new ApiError(400, 'expected_empty_object');
        }
    }

    public static function hex(mixed $value, int $length): string
    {
        if (!is_string($value) || strlen($value) !== $length || !ctype_xdigit($value)) {
            throw new ApiError(400, 'invalid_identifier');
        }

        return strtolower($value);
    }
}
