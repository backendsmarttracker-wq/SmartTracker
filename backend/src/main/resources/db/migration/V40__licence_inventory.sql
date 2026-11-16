CREATE TABLE licence_packs (
  id uuid PRIMARY KEY,
  organisation_id uuid NOT NULL REFERENCES organisations(id),
  source_pack_id uuid REFERENCES licence_packs(id),
  plan varchar(32) NOT NULL CHECK(plan IN ('BASIC_AI','VIDEO_AI','ADVANCED_AI')),
  duration_seconds bigint NOT NULL CHECK(duration_seconds BETWEEN 86400 AND 316224000),
  revoked boolean NOT NULL DEFAULT false,
  created_by uuid NOT NULL REFERENCES users(id),
  created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE licence_slots (
  id uuid PRIMARY KEY,
  pack_id uuid NOT NULL REFERENCES licence_packs(id),
  mint_pack_id uuid NOT NULL REFERENCES licence_packs(id),
  device_id uuid UNIQUE REFERENCES devices(id),
  remaining_seconds bigint NOT NULL CHECK(remaining_seconds>=0),
  expires_at timestamp,
  assigned_at timestamp,
  CHECK ((device_id IS NULL AND expires_at IS NULL AND assigned_at IS NULL)
      OR (device_id IS NOT NULL AND expires_at IS NOT NULL AND assigned_at IS NOT NULL))
);
CREATE INDEX idx_licence_packs_organisation ON licence_packs(organisation_id,created_at DESC,id);
CREATE INDEX idx_licence_packs_source ON licence_packs(source_pack_id);
CREATE INDEX idx_licence_slots_pack ON licence_slots(pack_id);
CREATE INDEX idx_licence_slots_expiry ON licence_slots(expires_at) WHERE device_id IS NOT NULL;

-- No entitlement is inferred from an old commercial plan label or platform/root status.
-- Inventory must be issued and slots explicitly assigned through the audited gateway.
