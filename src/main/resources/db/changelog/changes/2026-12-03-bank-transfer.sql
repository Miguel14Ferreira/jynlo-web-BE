ALTER TABLE desporto24.session_payment_setup ADD COLUMN IF NOT EXISTS iban VARCHAR(34);
ALTER TABLE desporto24.session_payment_setup ADD COLUMN IF NOT EXISTS iban_holder VARCHAR(70);
ALTER TABLE desporto24.tournament_payment_setup ADD COLUMN IF NOT EXISTS iban VARCHAR(34);
ALTER TABLE desporto24.tournament_payment_setup ADD COLUMN IF NOT EXISTS iban_holder VARCHAR(70);
