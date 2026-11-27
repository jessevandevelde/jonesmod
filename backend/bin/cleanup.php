<?php

declare(strict_types=1);

use Jonesmod\Config;
use Jonesmod\Database\Expiry;
use Jonesmod\Database\Queries;

require dirname(__DIR__) . '/bootstrap.php';

if (PHP_SAPI !== 'cli') {
    exit(1);
}

$config = new Config(dirname(__DIR__) . '/.env');
(new Expiry(new Queries($config->connect())))->clean();
