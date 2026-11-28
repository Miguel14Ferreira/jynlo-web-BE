ALTER TABLE desporto24.community ADD COLUMN IF NOT EXISTS players_can_rename BOOLEAN NOT NULL DEFAULT TRUE;
CREATE TABLE IF NOT EXISTS desporto24.community_player_rename (
    id BIGSERIAL PRIMARY KEY,
    community_id BIGINT NOT NULL,
    community_player_id BIGINT NOT NULL,
    old_name VARCHAR(120) NOT NULL,
    new_name VARCHAR(120) NOT NULL,
    changed_by VARCHAR(120) NOT NULL,
    by_admin BOOLEAN NOT NULL,
    changed_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_community_player_rename_community ON desporto24.community_player_rename (community_id, changed_at DESC);
