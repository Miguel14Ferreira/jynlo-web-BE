ALTER TABLE desporto24.profile ADD COLUMN IF NOT EXISTS review_account BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE desporto24.profile SET review_account = TRUE
 WHERE google_subject IS NOT NULL
   AND lower(email) ~ '^[a-z]+\.[0-9]{5}@gmail\.com$';
