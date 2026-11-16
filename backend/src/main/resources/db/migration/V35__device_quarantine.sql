CREATE TABLE device_quarantine (
    id UUID PRIMARY KEY,
    imei VARCHAR(32) NOT NULL UNIQUE,
    state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    first_seen_at TIMESTAMPTZ NOT NULL,
    last_seen_at TIMESTAMPTZ NOT NULL,
    reviewed_at TIMESTAMPTZ,
    reviewed_by UUID,
    device_id UUID,
    review_note VARCHAR(1000)
);
CREATE INDEX idx_device_quarantine_pending ON device_quarantine(state,first_seen_at,id);
CREATE TABLE device_quarantine_gate (id INTEGER PRIMARY KEY);
INSERT INTO device_quarantine_gate(id) VALUES(1);
