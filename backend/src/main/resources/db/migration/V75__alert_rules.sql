-- Account-scoped alert rules: an alert is only generated when its account has an enabled rule for the type.
CREATE TABLE alert_rules (
    id uuid PRIMARY KEY,
    organisation_id uuid NOT NULL REFERENCES organisations(id) ON DELETE CASCADE,
    name varchar(120) NOT NULL,
    type varchar(64) NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    conditions jsonb NOT NULL DEFAULT '{}'::jsonb,
    vehicle_ids jsonb NOT NULL DEFAULT '[]'::jsonb,
    notify_web boolean NOT NULL DEFAULT true,
    notify_email boolean NOT NULL DEFAULT false,
    emails jsonb NOT NULL DEFAULT '[]'::jsonb,
    cooldown_minutes integer NOT NULL DEFAULT 10 CHECK (cooldown_minutes BETWEEN 0 AND 1440),
    created_at timestamp NOT NULL DEFAULT now(),
    updated_at timestamp NOT NULL DEFAULT now(),
    created_by uuid REFERENCES users(id) ON DELETE SET NULL
);
CREATE INDEX idx_alert_rules_org_type ON alert_rules(organisation_id, type, enabled);

-- Which rule produced an alert (nullable: alerts for devices without an account, and history).
ALTER TABLE device_alerts ADD COLUMN IF NOT EXISTS alert_rule_id uuid;
ALTER TABLE device_alerts ADD COLUMN IF NOT EXISTS alert_rule_name varchar(120);

-- Extra recipients named on a rule; same lease/retry lifecycle as alert_email_deliveries.
CREATE TABLE alert_rule_email_deliveries (
    alert_id uuid NOT NULL REFERENCES device_alerts(id) ON DELETE CASCADE,
    recipient varchar(320) NOT NULL,
    rule_id uuid NOT NULL,
    subject varchar(200) NOT NULL,
    message_text text NOT NULL,
    status varchar(20) NOT NULL,
    attempts integer NOT NULL DEFAULT 0,
    next_attempt timestamp,
    lease_until timestamp,
    lease_token uuid,
    provider_id varchar(160),
    last_error varchar(160),
    created_at timestamp NOT NULL,
    updated_at timestamp NOT NULL,
    PRIMARY KEY (alert_id, recipient),
    CONSTRAINT chk_alert_rule_email_status CHECK (status IN ('PENDING','RUNNING','RETRY','ACCEPTED','SKIPPED','FAILED'))
);
CREATE INDEX idx_alert_rule_email_due ON alert_rule_email_deliveries(status, next_attempt);

-- Default rules for every existing account. Existing account speed/idle settings carry over as thresholds.
INSERT INTO alert_rules(id, organisation_id, name, type, enabled, conditions, vehicle_ids, notify_web, notify_email, emails, cooldown_minutes, created_at, updated_at)
SELECT gen_random_uuid(), o.id, d.name, d.type, d.enabled,
       CASE d.type
         WHEN 'OVERSPEED' THEN jsonb_build_object('speedKph', LEAST(300, GREATEST(5, COALESCE(o.default_speed_limit_kmh, 100))))
         WHEN 'IDLE_EXCEEDED' THEN jsonb_build_object('minutes', LEAST(1440, GREATEST(1, COALESCE(o.idle_threshold_minutes, 20))))
         ELSE d.conditions::jsonb
       END,
       '[]'::jsonb, true, false, '[]'::jsonb, 10, now(), now()
FROM organisations o
CROSS JOIN (VALUES
  ('Overspeed', 'OVERSPEED', true, '{"speedKph":100}'),
  ('Harsh braking', 'HARSH_BRAKE', true, '{}'),
  ('Harsh acceleration', 'HARSH_ACCEL', true, '{}'),
  ('Harsh cornering', 'HARSH_CORNERING', false, '{}'),
  ('Crash', 'CRASH', true, '{}'),
  ('Impact', 'IMPACT', false, '{}'),
  ('Zone entry', 'GEOFENCE_ENTER', true, '{}'),
  ('Zone exit', 'GEOFENCE_EXIT', true, '{}'),
  ('Place arrival', 'POI_ENTER', true, '{}'),
  ('Place departure', 'POI_EXIT', true, '{}'),
  ('Excessive idling', 'IDLE_EXCEEDED', true, '{"minutes":20}'),
  ('Ignition on', 'IGNITION_ON', true, '{}'),
  ('Ignition off', 'IGNITION_OFF', true, '{}'),
  ('Ignition anomaly', 'IGNITION_ANOMALY', false, '{}'),
  ('Unexpected movement', 'UNEXPECTED_MOVEMENT', false, '{}'),
  ('Vibration / shock', 'VIBRATION_SHOCK', false, '{}'),
  ('SOS / panic', 'SOS', true, '{}'),
  ('Door open', 'DOOR_OPEN', false, '{}'),
  ('Power cut', 'POWER_CUT', true, '{}'),
  ('Low vehicle battery', 'LOW_EXTERNAL_BATTERY', true, '{"voltage":11.5}'),
  ('Low tracker battery', 'LOW_INTERNAL_BATTERY', false, '{"voltage":3.6}'),
  ('GPS signal loss', 'GPS_SIGNAL_LOSS', false, '{"minutes":5}'),
  ('Low GPS signal', 'LOW_GPS_SIGNAL', false, '{}'),
  ('Dashcam alert', 'DASHCAM_ALERT', true, '{}'),
  ('Antenna cut', 'ANTENNA_CUT', true, '{}'),
  ('Service due', 'SERVICE_DUE', true, '{}'),
  ('Temperature', 'TEMPERATURE_ALERT', false, '{}'),
  ('Load change', 'WEIGHT_LOAD_CHANGE', false, '{}'),
  ('Device offline', 'DEVICE_OFFLINE', true, '{"minutes":60}'),
  ('Low fuel', 'LOW_FUEL', true, '{"percent":15}'),
  ('Fuel drainage', 'FUEL_DRAINAGE', true, '{"percent":10}'),
  ('Device tamper', 'DEVICE_TAMPER', true, '{}'),
  ('Towing', 'TOWING', true, '{}'),
  ('GPS jamming', 'GPS_JAMMING', false, '{}'),
  ('Power restored', 'POWER_RESTORED', false, '{}')
) AS d(name, type, enabled, conditions);
