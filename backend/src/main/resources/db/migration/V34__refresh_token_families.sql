ALTER TABLE refresh_tokens ADD COLUMN family_id UUID;
-- Legacy rows are conservatively grouped by account: their original chain identifier was not stored.
UPDATE refresh_tokens SET family_id = user_id WHERE family_id IS NULL;
ALTER TABLE refresh_tokens ALTER COLUMN family_id SET NOT NULL;
CREATE INDEX idx_refresh_family_active ON refresh_tokens(family_id) WHERE revoked_at IS NULL;
