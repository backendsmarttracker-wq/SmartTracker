CREATE TABLE fuel_reconcile_jobs (
    sensor_id uuid PRIMARY KEY REFERENCES devices(id),
    from_time timestamp with time zone NOT NULL,
    cursor_time timestamp with time zone,
    cursor_id uuid,
    completed boolean NOT NULL DEFAULT false,
    last_attempt_at timestamp with time zone
);
CREATE INDEX fuel_reconcile_ready_idx ON fuel_reconcile_jobs(completed,last_attempt_at);
INSERT INTO alert_rules(id,organisation_id,name,type,enabled,conditions,vehicle_ids,notify_web,notify_email,emails,cooldown_minutes,created_at,updated_at)
SELECT gen_random_uuid(),o.id,seed.name,seed.type,seed.enabled,seed.conditions::jsonb,'[]'::jsonb,true,false,'[]'::jsonb,10,now(),now()
FROM organisations o CROSS JOIN (VALUES ('Confirmed refuel', 'FUEL_REFUEL', true, '{}')) AS seed(name,type,enabled,conditions)
WHERE NOT EXISTS(SELECT 1 FROM alert_rules r WHERE r.organisation_id=o.id AND r.type=seed.type);
