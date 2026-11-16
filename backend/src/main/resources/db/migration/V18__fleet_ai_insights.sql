CREATE TABLE fleet_ai_insights (
    id UUID PRIMARY KEY,
    user_id UUID REFERENCES users(id),
    organisation_id UUID REFERENCES organisations(id),
    dedupe_key VARCHAR(180) NOT NULL,
    type VARCHAR(64) NOT NULL,
    category VARCHAR(40) NOT NULL,
    severity VARCHAR(16) NOT NULL,
    title VARCHAR(200) NOT NULL,
    summary TEXT NOT NULL,
    reason TEXT,
    entity_type VARCHAR(32),
    entity_id UUID,
    entity_name VARCHAR(160),
    metric_json TEXT,
    recommended_action TEXT,
    metadata_json TEXT,
    status VARCHAR(24) NOT NULL,
    first_observed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_observed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE,
    acknowledged_at TIMESTAMP WITH TIME ZONE,
    acknowledged_by UUID REFERENCES users(id),
    resolved_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_ai_insights_org_status_priority ON fleet_ai_insights(organisation_id, status, severity);
CREATE INDEX idx_ai_insights_user_status ON fleet_ai_insights(user_id, status);
CREATE INDEX idx_ai_insights_entity ON fleet_ai_insights(entity_type, entity_id, status);
CREATE INDEX idx_ai_insights_dedupe ON fleet_ai_insights(dedupe_key, organisation_id, user_id, status);
