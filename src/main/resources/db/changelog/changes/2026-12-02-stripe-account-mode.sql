-- Test-mode and live-mode Stripe accounts are different accounts: remember which mode each was made in,
-- so switching the platform to live keys asks organisers and venues to activate again instead of using a test account.
ALTER TABLE desporto24.stripe_connected_account ADD COLUMN IF NOT EXISTS livemode BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE desporto24.venue_stripe_account ADD COLUMN IF NOT EXISTS livemode BOOLEAN NOT NULL DEFAULT FALSE;
