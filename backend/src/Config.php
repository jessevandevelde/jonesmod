<?php

declare(strict_types=1);

namespace Jonesmod;

use PDO;
use RuntimeException;

final readonly class Config
{
    private array $values;

    public function __construct(string $file)
    {
        $this->values = is_file($file) ? parse_ini_file($file, scanner_mode: INI_SCANNER_RAW) : [];
    }

    public function get(string $name): string
    {
        $value = getenv($name);
        $value = $value === false ? ($this->values[$name] ?? '') : $value;
        if ($value === '') {
            throw new RuntimeException('Missing configuration: ' . $name);
        }

        return $value;
    }

    public function connect(): PDO
    {
        $options = [
            PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
            PDO::ATTR_EMULATE_PREPARES => false,
            PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        ];
        $certificateAuthority = getenv('DB_SSL_CA');
        if ($certificateAuthority !== false && $certificateAuthority !== '') {
            $options[PDO::MYSQL_ATTR_SSL_CA] = $certificateAuthority;
            $options[PDO::MYSQL_ATTR_SSL_VERIFY_SERVER_CERT] = true;
        }

        return new PDO($this->get('DB_DSN'), $this->get('DB_USER'), $this->get('DB_PASSWORD'), $options);
    }

    public function appUrl(): string
    {
        $url = rtrim($this->get('APP_URL'), '/');
        $https = preg_match('~^https://[^/?#@]+(?:/[^?#]*)?$~D', $url);
        $loopback = preg_match('~^http://127\.0\.0\.1(?::[0-9]+)?(?:/[^?#]*)?$~D', $url);
        if (!filter_var($url, FILTER_VALIDATE_URL) || (!$https && !$loopback)) {
            throw new RuntimeException('APP_URL must use HTTPS or HTTP on 127.0.0.1.');
        }

        return $url;
    }
}
