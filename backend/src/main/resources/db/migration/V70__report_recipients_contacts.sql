-- Scheduled report email: To/Cc/Bcc recipient lists, per-recipient delivery results and an account address book.
-- Expand-only: recipients_json is kept and mirrored from To so an application rollback keeps working.
ALTER TABLE report_schedules ADD COLUMN to_json TEXT NOT NULL DEFAULT '[]';
ALTER TABLE report_schedules ADD COLUMN cc_json TEXT NOT NULL DEFAULT '[]';
ALTER TABLE report_schedules ADD COLUMN bcc_json TEXT NOT NULL DEFAULT '[]';
UPDATE report_schedules SET to_json = recipients_json WHERE recipients_json IS NOT NULL AND recipients_json <> '';

ALTER TABLE report_delivery_runs ADD COLUMN delivery_json TEXT NOT NULL DEFAULT '[]';
ALTER TABLE report_delivery_runs ADD COLUMN notice VARCHAR(1000);
ALTER TABLE report_delivery_runs ADD COLUMN next_attempt_at TIMESTAMPTZ;
ALTER TABLE report_delivery_runs ADD COLUMN provider_message_id VARCHAR(100);
CREATE INDEX idx_report_run_provider_message ON report_delivery_runs(provider_message_id) WHERE provider_message_id IS NOT NULL;

CREATE TABLE report_contacts (
    id UUID PRIMARY KEY,
    version BIGINT NOT NULL DEFAULT 0,
    organisation_id UUID NOT NULL REFERENCES organisations(id),
    name VARCHAR(200) NOT NULL,
    email VARCHAR(254) NOT NULL,
    email_key VARCHAR(254) NOT NULL,
    company VARCHAR(200),
    job_title VARCHAR(120),
    phone VARCHAR(40),
    created_by UUID REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_report_contact_email UNIQUE (organisation_id, email_key)
);
CREATE INDEX idx_report_contacts_name ON report_contacts(organisation_id, lower(name));
