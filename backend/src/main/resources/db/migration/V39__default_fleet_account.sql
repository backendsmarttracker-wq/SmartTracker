ALTER TABLE organisations ADD COLUMN platform_default boolean NOT NULL DEFAULT false;
CREATE UNIQUE INDEX uq_organisations_platform_default ON organisations(platform_default) WHERE platform_default;

-- Reserved fleet account, not an identity or an automatic entitlement grant.
INSERT INTO organisations(id,name,slug,plan,status,admin_email,vehicle_limit,platform_default)
VALUES('a7d98b3c-5204-439f-91ce-134f7a42b801','SmartTracker','smarttracker','Basic + AI','Active','',10,true);

-- Preserve known customer ownership before falling back to the platform fleet.
UPDATE devices d SET organisation_id=u.organisation_id FROM users u
WHERE d.organisation_id IS NULL AND d.owner_user_id=u.id AND u.organisation_id IS NOT NULL;
UPDATE devices d SET organisation_id=g.organisation_id FROM devices g
WHERE d.organisation_id IS NULL AND d.gateway_device_id=g.id AND g.organisation_id IS NOT NULL;
UPDATE devices SET organisation_id='a7d98b3c-5204-439f-91ce-134f7a42b801' WHERE organisation_id IS NULL;

ALTER TABLE devices ALTER COLUMN organisation_id SET DEFAULT 'a7d98b3c-5204-439f-91ce-134f7a42b801';
ALTER TABLE devices ALTER COLUMN organisation_id SET NOT NULL;

CREATE FUNCTION protect_default_fleet_account() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.platform_default THEN
    IF TG_OP='DELETE' THEN RAISE EXCEPTION 'Default fleet account cannot be deleted'; END IF;
    IF NOT NEW.platform_default OR NEW.id<>OLD.id OR NEW.name<>'SmartTracker' OR NEW.slug<>'smarttracker'
       OR NEW.parent_id IS NOT NULL OR NEW.status<>'Active' THEN
      RAISE EXCEPTION 'Default fleet account identity and active status are protected';
    END IF;
  ELSIF TG_OP='UPDATE' AND NEW.platform_default THEN
    RAISE EXCEPTION 'Default fleet account cannot be reassigned';
  END IF;
  IF TG_OP='DELETE' THEN RETURN OLD; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER protect_default_fleet_account BEFORE UPDATE OR DELETE ON organisations
FOR EACH ROW EXECUTE FUNCTION protect_default_fleet_account();
