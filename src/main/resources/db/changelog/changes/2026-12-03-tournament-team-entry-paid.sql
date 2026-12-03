ALTER TABLE desporto24.community_tournament_team ADD COLUMN IF NOT EXISTS entry_paid_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE desporto24.tournament_online_payment ADD COLUMN IF NOT EXISTS team_id BIGINT;
