CREATE TABLE fleet_alert_states (
 device_id UUID PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
 payload TEXT NOT NULL DEFAULT '{}'
);
CREATE TABLE alert_journeys (
 id UUID PRIMARY KEY,
 device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
 destination_id UUID NOT NULL REFERENCES geofences(id) ON DELETE CASCADE,
 expected_arrival TIMESTAMP WITH TIME ZONE NOT NULL,
 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 arrived_at TIMESTAMP WITH TIME ZONE,
 delay_alerted_at TIMESTAMP WITH TIME ZONE,
 cancelled_at TIMESTAMP WITH TIME ZONE
);
CREATE UNIQUE INDEX idx_alert_journey_active_device ON alert_journeys(device_id)
 WHERE arrived_at IS NULL AND cancelled_at IS NULL;
CREATE INDEX idx_alert_journey_due ON alert_journeys(expected_arrival)
 WHERE arrived_at IS NULL AND cancelled_at IS NULL AND delay_alerted_at IS NULL;
ALTER TABLE trips ADD COLUMN stationary_since TIMESTAMP WITH TIME ZONE;

ALTER TABLE device_alerts ADD COLUMN in_trip BOOLEAN NOT NULL DEFAULT false;
