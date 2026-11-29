CREATE TABLE IF NOT EXISTS desporto24.story_highlight (
    id BIGSERIAL PRIMARY KEY,
    profile_id BIGINT NOT NULL,
    title VARCHAR(40) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_story_highlight_profile ON desporto24.story_highlight (profile_id);
CREATE TABLE IF NOT EXISTS desporto24.story_highlight_item (
    id BIGSERIAL PRIMARY KEY,
    highlight_id BIGINT NOT NULL REFERENCES desporto24.story_highlight(id) ON DELETE CASCADE,
    story_id BIGINT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_story_highlight_item UNIQUE (highlight_id, story_id)
);
CREATE INDEX IF NOT EXISTS ix_story_highlight_item_story ON desporto24.story_highlight_item (story_id);
