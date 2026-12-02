-- Guests (no account) can pay in the app too: their payment points to the guest request instead of a participant.
ALTER TABLE desporto24.session_online_payment ALTER COLUMN participant_id DROP NOT NULL;
ALTER TABLE desporto24.session_online_payment ADD COLUMN IF NOT EXISTS guest_request_id BIGINT;
CREATE INDEX IF NOT EXISTS idx_session_online_payment_guest ON desporto24.session_online_payment (guest_request_id);
