CREATE TABLE IF NOT EXISTS desporto24.social_story_vote (
    id BIGSERIAL PRIMARY KEY,
    story_id BIGINT NOT NULL,
    sticker_index INT NOT NULL,
    profile_id BIGINT NOT NULL,
    option_index INT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_story_vote UNIQUE (story_id, sticker_index, profile_id)
);
CREATE TABLE IF NOT EXISTS desporto24.social_story_answer (
    id BIGSERIAL PRIMARY KEY,
    story_id BIGINT NOT NULL,
    sticker_index INT NOT NULL,
    profile_id BIGINT NOT NULL,
    content VARCHAR(200) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_story_answer_story ON desporto24.social_story_answer (story_id, sticker_index);
