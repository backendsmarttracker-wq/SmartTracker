CREATE TABLE security_audit_events (
    id UUID PRIMARY KEY,
    event_type VARCHAR(80) NOT NULL,
    actor_id UUID,
    subject_id UUID,
    occurred_at TIMESTAMPTZ NOT NULL,
    details TEXT NOT NULL DEFAULT '{}'
);
CREATE INDEX idx_security_audit_time ON security_audit_events(occurred_at DESC,id);
CREATE OR REPLACE FUNCTION smarttracker_deny_audit_change() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'Security audit records are append-only';
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER security_audit_append_only BEFORE UPDATE OR DELETE ON security_audit_events
FOR EACH ROW EXECUTE FUNCTION smarttracker_deny_audit_change();
