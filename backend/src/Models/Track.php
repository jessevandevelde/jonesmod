<?php

declare(strict_types=1);

namespace Jonesmod\Models;

final readonly class Track
{
    public function __construct(public string $id, public string $title, public string $artist, public string $artwork)
    {
    }

    public static function fromPlayback(array $playback): ?self
    {
        $item = $playback['item'] ?? null;
        if (($playback['is_playing'] ?? false) !== true || ($item['type'] ?? null) !== 'track') {
            return null;
        }

        $id = $item['id'] ?? '';
        $title = $item['name'] ?? '';
        if (!is_string($id) || !preg_match('/^[A-Za-z0-9]{22}$/D', $id) || !is_string($title) || $title === '') {
            return null;
        }

        $artists = [];
        foreach ($item['artists'] ?? [] as $artist) {
            if (is_string($artist['name'] ?? null)) {
                $artists[] = $artist['name'];
            }
        }

        $artwork = '';
        foreach (array_reverse($item['album']['images'] ?? []) as $image) {
            $url = $image['url'] ?? '';
            if (is_string($url) && preg_match('~^https://i\.scdn\.co/image/[a-f0-9]{40,64}$~D', $url)) {
                $artwork = $url;
                break;
            }
        }

        return new self($id, mb_substr($title, 0, 512), mb_substr(implode(', ', $artists), 0, 512), $artwork);
    }
}
