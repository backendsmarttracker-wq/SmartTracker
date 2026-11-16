ALTER TABLE users ADD COLUMN IF NOT EXISTS access_profile_id UUID;
ALTER TABLE users ADD COLUMN IF NOT EXISTS token_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE users ADD COLUMN IF NOT EXISTS access_version BIGINT NOT NULL DEFAULT 0;
CREATE INDEX IF NOT EXISTS idx_fleet_records_org_type ON fleet_records (organisation_id, record_type);
CREATE INDEX IF NOT EXISTS idx_users_access_profile ON users (access_profile_id);
ALTER TABLE users ADD CONSTRAINT fk_users_access_profile FOREIGN KEY (access_profile_id) REFERENCES fleet_records(id);
