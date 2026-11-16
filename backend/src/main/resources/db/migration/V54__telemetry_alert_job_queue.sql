-- Alert evaluation work moves out of telemetry_events into a small dedicated queue. Claims and per-tracker ordering
-- checks then touch only open work instead of the full telemetry history, and finishing a job deletes its queue row
-- instead of updating a telemetry row. DEAD rows remain for inspection and never block later jobs.
CREATE TABLE telemetry_alert_jobs (
    event_id uuid PRIMARY KEY REFERENCES telemetry_events(id) ON DELETE CASCADE,
    device_id uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    received_at timestamp NOT NULL,
    event_time timestamp NOT NULL,
    status varchar(16) NOT NULL CHECK(status IN ('PENDING','RETRY','DEAD')),
    attempts integer NOT NULL DEFAULT 0 CHECK(attempts>=0),
    next_attempt timestamp,
    last_error varchar(100)
);
CREATE INDEX idx_alert_job_ready ON telemetry_alert_jobs(next_attempt,received_at,event_id) WHERE status IN ('PENDING','RETRY');
CREATE INDEX idx_alert_job_device_order ON telemetry_alert_jobs(device_id,received_at,event_id) WHERE status IN ('PENDING','RETRY');
CREATE INDEX idx_alert_job_dead ON telemetry_alert_jobs(device_id) WHERE status='DEAD';

-- Carry over open work (served by the existing V48 status index), then retire the per-row queue markers.
INSERT INTO telemetry_alert_jobs(event_id,device_id,received_at,event_time,status,attempts,next_attempt,last_error)
SELECT id,device_id,received_at,event_time,alert_status,LEAST(alert_attempts,8),COALESCE(alert_next_attempt,received_at),alert_error
FROM telemetry_events WHERE alert_status IN ('PENDING','RETRY');
UPDATE telemetry_events SET alert_status='QUEUED' WHERE alert_status IN ('PENDING','RETRY');
-- The history-wide queue indexes are no longer read and only slow telemetry inserts.
DROP INDEX IF EXISTS idx_telemetry_device_alert_order;
DROP INDEX IF EXISTS idx_telemetry_alert_jobs;
