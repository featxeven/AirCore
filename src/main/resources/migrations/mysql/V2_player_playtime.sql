ALTER TABLE {prefix}players ADD COLUMN playtime BIGINT NOT NULL DEFAULT 0 AFTER last_seen_at;
ALTER TABLE {prefix}players ADD KEY idx_playtime (playtime, uuid);