ALTER TABLE desporto24.session ADD COLUMN IF NOT EXISTS registration_open_announced_at TIMESTAMP WITH TIME ZONE;
-- Call-ups that already opened must not be announced again after this release.
UPDATE desporto24.session SET registration_open_announced_at = CURRENT_TIMESTAMP
 WHERE registration_opening_mode = 'SCHEDULED' AND registration_opens_at IS NOT NULL
   AND registration_opens_at <= CURRENT_TIMESTAMP AND registration_open_announced_at IS NULL;
