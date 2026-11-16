CREATE TABLE webhook_receipts (
    provider VARCHAR(32) NOT NULL,
    event_id VARCHAR(200) NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY(provider,event_id)
);
