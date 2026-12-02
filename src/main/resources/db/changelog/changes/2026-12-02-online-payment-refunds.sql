-- Refunds for in-app payments: Stripe needs the PaymentIntent to refund, and we keep when it happened.
ALTER TABLE desporto24.session_online_payment ADD COLUMN IF NOT EXISTS payment_intent_id VARCHAR(128);
ALTER TABLE desporto24.session_online_payment ADD COLUMN IF NOT EXISTS refunded_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE desporto24.venue_online_payment ADD COLUMN IF NOT EXISTS payment_intent_id VARCHAR(128);
ALTER TABLE desporto24.venue_online_payment ADD COLUMN IF NOT EXISTS refunded_at TIMESTAMP WITH TIME ZONE;
CREATE INDEX IF NOT EXISTS idx_session_online_payment_session ON desporto24.session_online_payment (session_id);
CREATE INDEX IF NOT EXISTS idx_session_online_payment_intent ON desporto24.session_online_payment (payment_intent_id);
CREATE INDEX IF NOT EXISTS idx_venue_online_payment_intent ON desporto24.venue_online_payment (payment_intent_id);
