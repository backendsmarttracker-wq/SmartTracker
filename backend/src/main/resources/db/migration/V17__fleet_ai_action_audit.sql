CREATE TABLE fleet_ai_action_audits (
    id UUID PRIMARY KEY,
    request_id UUID NOT NULL,
    user_id UUID NOT NULL REFERENCES users(id),
    organisation_id UUID REFERENCES organisations(id),
    action VARCHAR(80) NOT NULL,
    safety_level VARCHAR(40) NOT NULL,
    parameters_json TEXT NOT NULL,
    recommendation TEXT,
    status VARCHAR(24) NOT NULL,
    execution_result TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    confirmed_at TIMESTAMP WITH TIME ZONE,
    executed_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX idx_fleet_ai_actions_user_created ON fleet_ai_action_audits(user_id, created_at DESC);
CREATE INDEX idx_fleet_ai_actions_org_created ON fleet_ai_action_audits(organisation_id, created_at DESC);
