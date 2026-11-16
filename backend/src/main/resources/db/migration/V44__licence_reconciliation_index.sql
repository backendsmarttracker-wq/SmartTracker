-- Bounded origin-inventory reconciliation uses mint provenance after delegation and renewal.
CREATE INDEX IF NOT EXISTS idx_licence_slots_mint ON licence_slots(mint_pack_id);
