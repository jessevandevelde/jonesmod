<?php

declare(strict_types=1);

namespace Jonesmod\Services;

use RuntimeException;

final readonly class TokenVault
{
    private string $key;

    public function __construct(string $encodedKey)
    {
        $key = base64_decode($encodedKey, true);
        if ($key === false || strlen($key) !== SODIUM_CRYPTO_SECRETBOX_KEYBYTES) {
            throw new RuntimeException('TOKEN_KEY must encode 32 random bytes.');
        }

        $this->key = $key;
    }

    public function encrypt(string $value): string
    {
        $nonce = random_bytes(SODIUM_CRYPTO_SECRETBOX_NONCEBYTES);
        return $nonce . sodium_crypto_secretbox($value, $nonce, $this->key);
    }

    public function decrypt(string $ciphertext): string
    {
        $size = SODIUM_CRYPTO_SECRETBOX_NONCEBYTES;
        $value = sodium_crypto_secretbox_open(substr($ciphertext, $size), substr($ciphertext, 0, $size), $this->key);
        if ($value === false) {
            throw new RuntimeException('Unable to decrypt Spotify token.');
        }

        return $value;
    }
}
