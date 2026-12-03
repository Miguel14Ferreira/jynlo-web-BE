CREATE TABLE IF NOT EXISTS desporto24.tournament_online_payment (
    checkout_session_id VARCHAR(128) PRIMARY KEY,
    tournament_id BIGINT NOT NULL,
    profile_id BIGINT NOT NULL,
    stripe_account_id VARCHAR(64) NOT NULL,
    amount_cents INTEGER NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    paid_at TIMESTAMP WITH TIME ZONE,
    payment_intent_id VARCHAR(128),
    refunded_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX IF NOT EXISTS idx_tournament_online_payment_tournament ON desporto24.tournament_online_payment (tournament_id);
CREATE INDEX IF NOT EXISTS idx_tournament_online_payment_intent ON desporto24.tournament_online_payment (payment_intent_id);
ALTER TABLE desporto24.tournament_payment_setup ADD COLUMN IF NOT EXISTS online_account_username VARCHAR(80);
