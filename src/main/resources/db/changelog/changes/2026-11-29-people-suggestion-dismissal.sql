CREATE TABLE IF NOT EXISTS desporto24.people_suggestion_dismissal (
    id BIGSERIAL PRIMARY KEY,
    viewer_id BIGINT NOT NULL,
    dismissed_id BIGINT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT uq_people_suggestion_dismissal UNIQUE (viewer_id, dismissed_id)
);
