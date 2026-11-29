CREATE TABLE minecraft_challenges (
    challenge_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    expires_at BIGINT UNSIGNED NOT NULL,
    INDEX (expires_at)
) ENGINE=InnoDB;

CREATE TABLE players (
    uuid CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    session_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
    session_expires_at BIGINT UNSIGNED NOT NULL,
    oauth_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL UNIQUE,
    oauth_expires_at BIGINT UNSIGNED NOT NULL DEFAULT 0,
    oauth_claimed BOOLEAN NOT NULL DEFAULT FALSE,
    access_token VARBINARY(4096) NULL,
    refresh_token VARBINARY(4096) NULL,
    token_expires_at BIGINT UNSIGNED NOT NULL DEFAULT 0,
    server_scope CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    track_id CHAR(22) CHARACTER SET ascii COLLATE ascii_bin NULL,
    activity_expires_at BIGINT UNSIGNED NOT NULL DEFAULT 0,
    next_poll_at BIGINT UNSIGNED NOT NULL DEFAULT 0,
    poll_ticket CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    INDEX (activity_expires_at),
    INDEX (session_expires_at)
) ENGINE=InnoDB;

CREATE TABLE tracks (
    id CHAR(22) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    title VARCHAR(512) NOT NULL,
    artist VARCHAR(512) NOT NULL,
    artwork_url VARCHAR(255) NOT NULL,
    expires_at BIGINT UNSIGNED NOT NULL,
    INDEX (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE rate_limits (
    bucket CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    window_end BIGINT UNSIGNED NOT NULL,
    hits INT UNSIGNED NOT NULL,
    PRIMARY KEY (bucket, window_end),
    INDEX (window_end)
) ENGINE=InnoDB;

CREATE TABLE service_limits (
    service VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    blocked_until BIGINT UNSIGNED NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS dungeon_rooms (
    run_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    cell TINYINT UNSIGNED NOT NULL,
    found SMALLINT UNSIGNED NOT NULL,
    total SMALLINT UNSIGNED NOT NULL,
    expires_at BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (run_hash, cell),
    INDEX (expires_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS dungeon_runs (
    instance_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    run_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    started_at BIGINT UNSIGNED NOT NULL,
    expires_at BIGINT UNSIGNED NOT NULL,
    INDEX (expires_at)
) ENGINE=InnoDB;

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
