-- Stalled SUBMITTING claims are moved to UNCONFIRMED by a bounded, conditional sweeper (never replayed).
CREATE INDEX IF NOT EXISTS idx_device_command_attempts_submitting
    ON device_command_attempts(updated_at, id) WHERE status = 'SUBMITTING';
-- Submission evidence is limited to known controls and outcomes, including REJECTED for a dispatch-time re-check failure.
ALTER TABLE device_command_attempts ADD CONSTRAINT ck_device_command_attempts_status
    CHECK (status IN ('SUBMITTING','SENT','PENDING','DELIVERED','FAILED','UNCONFIRMED','REJECTED'));
ALTER TABLE device_command_attempts ADD CONSTRAINT ck_device_command_attempts_action
    CHECK (action IN ('IMMOBILISE','MOBILISE','CAMERA_RELAY_112','CAMERA_RELAY_113'));
