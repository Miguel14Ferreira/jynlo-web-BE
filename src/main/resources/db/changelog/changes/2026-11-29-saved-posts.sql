CREATE TABLE IF NOT EXISTS desporto24.social_post_saved (
    id BIGSERIAL PRIMARY KEY,
    viewer_id BIGINT NOT NULL,
    post_id BIGINT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_social_post_saved_viewer_post UNIQUE (viewer_id, post_id)
);
CREATE INDEX IF NOT EXISTS ix_social_post_saved_post ON desporto24.social_post_saved (post_id);
