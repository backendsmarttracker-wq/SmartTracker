-- Licence expiry notices: one notice per tier per expiry date (a renewal moves expires_at and re-arms them).
ALTER TABLE licence_slots ADD COLUMN expiry_notice_tier varchar(16);
ALTER TABLE licence_slots ADD COLUMN expiry_notice_for timestamp with time zone;
ALTER TABLE licence_slots ADD COLUMN renewal_failure_notice_for timestamp with time zone;

-- Accounts created before these alert types existed get the default (enabled) rules, like newly seeded accounts.
INSERT INTO alert_rules(id,organisation_id,name,type,enabled,conditions,vehicle_ids,notify_web,notify_email,emails,cooldown_minutes,created_at,updated_at)
SELECT gen_random_uuid(),o.id,t.name,t.type,t.enabled,t.conditions::jsonb,'[]'::jsonb,true,false,'[]'::jsonb,0,now(),now()
FROM organisations o
CROSS JOIN (VALUES
    ('Licence expiry', 'LICENCE_EXPIRY', true, '{}'),
    ('Licence renewal failed', 'LICENCE_RENEWAL_FAILED', true, '{}')
) AS t(name,type,enabled,conditions)
WHERE EXISTS(SELECT 1 FROM alert_rules r WHERE r.organisation_id=o.id)
  AND NOT EXISTS(SELECT 1 FROM alert_rules r WHERE r.organisation_id=o.id AND r.type=t.type);

-- Standard starting licence policy (7 days' grace, renewal 7 days ahead) for accounts that never saved one.
-- Automatic renewal stays off: it needs an administrator's explicit approval.
INSERT INTO licence_policies(organisation_id,grace_days,auto_renew,lead_days,token_version,updated_at)
SELECT o.id,7,false,7,0,now() FROM organisations o WHERE NOT EXISTS(SELECT 1 FROM licence_policies p WHERE p.organisation_id=o.id);
