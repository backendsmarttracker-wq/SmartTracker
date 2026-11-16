-- Existing telemetry is not replayed into customer alerts. New live samples explicitly enqueue work.
ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS power_cut boolean;
ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS gps_fix boolean;
ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS reported_fuel_pct double precision;
ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS ingest_account_id uuid;
ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS alert_status varchar(16) NOT NULL DEFAULT 'SKIPPED';
ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS alert_attempts integer NOT NULL DEFAULT 0;
ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS alert_next_attempt timestamp;
ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS alert_error varchar(100);
CREATE INDEX IF NOT EXISTS idx_telemetry_alert_jobs ON telemetry_events(alert_status,alert_next_attempt,received_at,id);
CREATE INDEX IF NOT EXISTS idx_telemetry_device_alert_order ON telemetry_events(device_id,received_at,id) WHERE alert_status IN ('PENDING','RETRY');
CREATE TABLE alert_rule_state (
    state_key varchar(200) PRIMARY KEY,
    device_id uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    payload text NOT NULL,
    expires_at timestamp NOT NULL
);
CREATE INDEX idx_alert_state_device ON alert_rule_state(device_id);
CREATE INDEX idx_alert_state_expiry ON alert_rule_state(expires_at);
