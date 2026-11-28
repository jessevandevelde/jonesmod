CREATE TABLE IF NOT EXISTS dungeon_runs (
    instance_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    run_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    started_at BIGINT UNSIGNED NOT NULL,
    expires_at BIGINT UNSIGNED NOT NULL,
    INDEX (expires_at)
) ENGINE=InnoDB;
