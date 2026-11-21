CREATE TABLE location_shares (
    id UUID PRIMARY KEY,
    device_id UUID NOT NULL REFERENCES devices(id),
    organisation_id UUID NOT NULL REFERENCES organisations(id),
    created_by UUID NOT NULL REFERENCES users(id),
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMP NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT now(),
    revoked_at TIMESTAMP
);
CREATE INDEX idx_location_shares_device ON location_shares(device_id, created_at);
