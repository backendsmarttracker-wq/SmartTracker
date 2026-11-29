-- Run with psql -v actor_id=<protected-owner-uuid> -v apply=false -f this-file.
-- Set apply=true only after reviewing the report. Existing assignments are never replaced.
-- Uses existing Advanced + AI inventory in each device's own account; creates no seats.
\set ON_ERROR_STOP on
BEGIN;
SELECT set_config('smarttracker.repair_actor', :'actor_id', true);
SELECT set_config('smarttracker.repair_apply', :'apply', true);
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';
DO $$
DECLARE tracker record; chosen record; actor uuid; assigned integer := 0; missing integer := 0;
BEGIN
  actor := current_setting('smarttracker.repair_actor')::uuid;
  IF NOT EXISTS(SELECT 1 FROM users u JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id WHERE u.id=actor AND u.enabled AND r.name='SUPER_ADMIN') THEN
    RAISE EXCEPTION 'A verified protected owner is required';
  END IF;
  -- Lock devices first, then packs in stable order, matching normal licence assignment.
  FOR tracker IN SELECT d.id,d.organisation_id FROM devices d
    JOIN organisations o ON o.id=d.organisation_id
    WHERE d.archived_at IS NULL AND d.gateway_device_id IS NULL AND lower(coalesce(d.device_type,''))<>'fuel sensor'
      AND lower(o.status) IN ('active','trial')
      AND NOT EXISTS(SELECT 1 FROM licence_slots s WHERE s.device_id=d.id)
    ORDER BY d.id FOR UPDATE OF d
  LOOP
    PERFORM p.id FROM licence_packs p WHERE p.organisation_id=tracker.organisation_id ORDER BY p.id FOR UPDATE;
    SELECT s.id,s.remaining_seconds INTO chosen FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id
      WHERE p.organisation_id=tracker.organisation_id AND p.plan='ADVANCED_AI' AND NOT p.revoked
        AND s.device_id IS NULL AND s.remaining_seconds>0
        AND NOT EXISTS(WITH RECURSIVE parents AS (
          SELECT id,source_pack_id,revoked,0 depth FROM licence_packs WHERE id=p.id
          UNION ALL SELECT a.id,a.source_pack_id,a.revoked,parents.depth+1 FROM licence_packs a JOIN parents ON a.id=parents.source_pack_id WHERE parents.depth<32
        ) SELECT 1 FROM parents WHERE revoked OR depth=32)
      ORDER BY p.id,s.remaining_seconds,s.id LIMIT 1 FOR UPDATE OF s;
    IF chosen.id IS NULL THEN missing := missing+1; RAISE NOTICE 'No available Advanced + AI seat: device %, account %',tracker.id,tracker.organisation_id; CONTINUE; END IF;
    UPDATE licence_slots SET device_id=tracker.id,assigned_at=timezone('UTC',now()),expires_at=timezone('UTC',now())+chosen.remaining_seconds*interval '1 second' WHERE id=chosen.id;
    INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details)
      VALUES(gen_random_uuid(),'LICENCE_ASSIGNED',actor,chosen.id,timezone('UTC',now()),json_build_object('accountId',tracker.organisation_id,'relatedId',tracker.id,'quantity',1,'operation','REPAIR_UNLICENSED_REGISTRATION')::text);
    assigned := assigned+1;
    RAISE NOTICE 'Assigned existing seat % to device %',chosen.id,tracker.id;
  END LOOP;
  RAISE NOTICE 'Assigned: %, unresolved: %',assigned,missing;
  IF current_setting('smarttracker.repair_apply')<>'true' THEN RAISE EXCEPTION 'Dry run complete; transaction rolled back. Re-run with apply=true to commit.'; END IF;
END $$;
COMMIT;
