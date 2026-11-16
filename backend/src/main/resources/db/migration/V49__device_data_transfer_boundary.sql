-- No raw history is reassigned or deleted. Existing fleets retain their current historical visibility.
-- Only an explicit subsequent ownership transfer establishes a new measurement-time boundary.
ALTER TABLE devices ADD COLUMN IF NOT EXISTS data_visible_from timestamp;
