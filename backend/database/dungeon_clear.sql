CREATE TABLE IF NOT EXISTS dungeon_clear_sessions (
    run_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    payload MEDIUMTEXT NOT NULL,
    expires_at BIGINT UNSIGNED NOT NULL,
    INDEX (expires_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS dungeon_clear_history (
    run_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    layout MEDIUMTEXT NOT NULL,
    recorded_at BIGINT UNSIGNED NOT NULL
) ENGINE=InnoDB;
