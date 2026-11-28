CREATE TABLE IF NOT EXISTS dungeon_rooms (
    run_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    cell TINYINT UNSIGNED NOT NULL,
    found SMALLINT UNSIGNED NOT NULL,
    total SMALLINT UNSIGNED NOT NULL,
    expires_at BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (run_hash, cell),
    INDEX (expires_at)
) ENGINE=InnoDB;
