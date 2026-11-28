CREATE TABLE IF NOT EXISTS desporto24.community_player_block (
    id BIGSERIAL PRIMARY KEY,
    community_id BIGINT NOT NULL,
    profile_id BIGINT,
    community_player_id BIGINT,
    normalized_name VARCHAR(120),
    display_name VARCHAR(120) NOT NULL,
    blocked_until TIMESTAMP WITH TIME ZONE,
    created_by VARCHAR(120) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_community_player_block_community ON desporto24.community_player_block (community_id);
