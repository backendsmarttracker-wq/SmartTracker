CREATE TABLE licence_policies (
    organisation_id uuid PRIMARY KEY REFERENCES organisations(id) ON DELETE CASCADE,
    grace_days integer NOT NULL DEFAULT 0 CHECK(grace_days BETWEEN 0 AND 30),
    auto_renew boolean NOT NULL DEFAULT false,
    lead_days integer NOT NULL DEFAULT 0 CHECK(lead_days BETWEEN 0 AND 60),
    authorised_by uuid REFERENCES users(id) ON DELETE SET NULL,
    token_version bigint NOT NULL,
    updated_at timestamp NOT NULL
);
ALTER TABLE licence_slots ADD COLUMN auto_renew_attempted_at timestamp;
CREATE INDEX idx_licence_auto_renew_scan ON licence_slots(auto_renew_attempted_at,expires_at,id) WHERE device_id IS NOT NULL;
