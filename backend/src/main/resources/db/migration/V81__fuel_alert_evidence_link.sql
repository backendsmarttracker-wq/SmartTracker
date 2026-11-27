ALTER TABLE device_alerts ADD COLUMN fuel_event_id uuid REFERENCES fuel_detections(id);
CREATE UNIQUE INDEX device_alerts_fuel_event_idx ON device_alerts(fuel_event_id) WHERE fuel_event_id IS NOT NULL;
