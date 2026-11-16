CREATE TABLE alert_email_deliveries (
    alert_id uuid NOT NULL REFERENCES device_alerts(id) ON DELETE CASCADE,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    setting_id uuid NOT NULL,
    recipient varchar(320) NOT NULL,
    subject varchar(200) NOT NULL,
    message_text text NOT NULL,
    status varchar(20) NOT NULL,
    attempts integer NOT NULL DEFAULT 0,
    next_attempt timestamp,
    lease_until timestamp,
    lease_token uuid,
    provider_id varchar(160),
    provider_state varchar(20),
    last_error varchar(160),
    created_at timestamp NOT NULL,
    updated_at timestamp NOT NULL,
    PRIMARY KEY(alert_id,user_id),
    CONSTRAINT chk_alert_email_status CHECK(status IN ('PENDING','RUNNING','RETRY','ACCEPTED','SKIPPED','FAILED'))
);
CREATE INDEX idx_alert_email_due ON alert_email_deliveries(status,next_attempt);
CREATE INDEX idx_alert_email_provider ON alert_email_deliveries(provider_id);
CREATE TABLE alert_email_provider_events (
    provider_id varchar(160) PRIMARY KEY,
    state varchar(20) NOT NULL,
    precedence integer NOT NULL,
    updated_at timestamp NOT NULL
);
