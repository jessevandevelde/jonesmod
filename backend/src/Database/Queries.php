<?php

declare(strict_types=1);

namespace Jonesmod\Database;

use PDO;
use PDOStatement;

final readonly class Queries
{
    public function __construct(private PDO $pdo)
    {
    }

    public function run(string $sql, array $parameters = []): PDOStatement
    {
        $statement = $this->pdo->prepare($sql);
        $statement->execute($parameters);
        return $statement;
    }
}
