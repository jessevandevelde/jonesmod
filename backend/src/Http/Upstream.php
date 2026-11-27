<?php

declare(strict_types=1);

namespace Jonesmod\Http;

final class Upstream
{
    public function request(string $url, array $headers = [], ?array $form = null): UpstreamResponse
    {
        $responseHeaders = [];
        $body = '';
        $handle = curl_init($url);
        curl_setopt_array($handle, [
            CURLOPT_CONNECTTIMEOUT => 3,
            CURLOPT_TIMEOUT => 5,
            CURLOPT_PROTOCOLS => CURLPROTO_HTTPS,
            CURLOPT_FOLLOWLOCATION => false,
            CURLOPT_HTTPHEADER => [...$headers, 'Accept: application/json'],
            CURLOPT_HEADERFUNCTION => static function ($handle, string $line) use (&$responseHeaders): int {
                if (str_contains($line, ':')) {
                    [$name, $value] = explode(':', $line, 2);
                    $responseHeaders[strtolower($name)] = trim($value);
                }

                return strlen($line);
            },
            CURLOPT_WRITEFUNCTION => static function ($handle, string $chunk) use (&$body): int {
                if (strlen($body) + strlen($chunk) > 65536) {
                    return 0;
                }

                $body .= $chunk;
                return strlen($chunk);
            },
        ]);

        if ($form !== null) {
            curl_setopt($handle, CURLOPT_POST, true);
            curl_setopt($handle, CURLOPT_POSTFIELDS, http_build_query($form));
        }

        try {
            if (!curl_exec($handle)) {
                throw new ApiError(503, 'upstream_unavailable');
            }

            $status = (int) curl_getinfo($handle, CURLINFO_RESPONSE_CODE);
            $data = json_decode($body, true, 32);
            return new UpstreamResponse($status, $responseHeaders, is_array($data) ? $data : []);
        } finally {
            curl_close($handle);
        }
    }
}
