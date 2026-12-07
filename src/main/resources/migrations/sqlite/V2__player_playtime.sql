ALTER TABLE {prefix}players ADD COLUMN playtime BIGINT NOT NULL DEFAULT 0;
CREATE INDEX IF NOT EXISTS idx_{prefix}players_playtime ON {prefix}players (playtime, uuid);