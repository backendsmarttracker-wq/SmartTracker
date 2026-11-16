ALTER TABLE organisations ADD COLUMN parent_id UUID REFERENCES organisations(id);
ALTER TABLE organisations ADD CONSTRAINT organisations_not_own_parent CHECK(parent_id IS NULL OR parent_id<>id);
CREATE INDEX idx_organisations_parent ON organisations(parent_id,id);

-- Serialize topology validation across API instances; a null parent never grants platform authority.
CREATE OR REPLACE FUNCTION smarttracker_check_account_parent() RETURNS trigger AS $$
BEGIN
    PERFORM pg_advisory_xact_lock(781204917);
    IF NEW.parent_id IS NOT NULL AND EXISTS (
        WITH RECURSIVE ancestors AS (
            SELECT id,parent_id FROM organisations WHERE id=NEW.parent_id
            UNION
            SELECT parent.id,parent.parent_id FROM organisations parent JOIN ancestors child ON parent.id=child.parent_id
        ) SELECT 1 FROM ancestors WHERE id=NEW.id
    ) THEN RAISE EXCEPTION 'Account hierarchy cannot contain a cycle'; END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER organisations_parent_guard BEFORE INSERT OR UPDATE OF parent_id ON organisations
FOR EACH ROW EXECUTE FUNCTION smarttracker_check_account_parent();
