-- Secondary account links: a linked account can see a vehicle (map, history, alerts, reports) while the owning
-- account keeps ownership and pays the licence seat. Ownership changes (primary) move the device instead.
-- Who linked what and when is recorded by the device-change audit trail.
CREATE TABLE device_account_links (
    device_id uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    organisation_id uuid NOT NULL REFERENCES organisations(id) ON DELETE CASCADE,
    PRIMARY KEY (device_id, organisation_id)
);
CREATE INDEX idx_device_account_links_account ON device_account_links (organisation_id, device_id);
