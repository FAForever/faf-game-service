-- The latest snapshot of each open game, so the game service can restore its games after a restart.
CREATE TABLE game_snapshot
(
    game_id        INTEGER PRIMARY KEY,
    -- The version of the JSON format the snapshot was written in
    format_version SMALLINT    NOT NULL,
    snapshot       JSONB       NOT NULL,
    recorded_at    TIMESTAMPTZ NOT NULL
);
