CREATE TABLE IF NOT EXISTS fleet_records (
    id UUID PRIMARY KEY,
    organisation_id UUID REFERENCES organisations(id) ON DELETE CASCADE,
    created_by UUID REFERENCES users(id) ON DELETE SET NULL,
    record_type VARCHAR(40) NOT NULL,
    name VARCHAR(200) NOT NULL,
    payload TEXT NOT NULL DEFAULT '{}',
    active BOOLEAN NOT NULL DEFAULT true,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_fleet_records_org_type
    ON fleet_records(organisation_id, record_type, updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_fleet_records_type
    ON fleet_records(record_type, updated_at DESC);
