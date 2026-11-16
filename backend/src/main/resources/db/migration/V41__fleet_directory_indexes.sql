CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_devices_created_id ON devices(created_at DESC,id DESC);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_devices_org_created_id ON devices(organisation_id,created_at DESC,id DESC);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_devices_owner_created_id ON devices(owner_user_id,created_at DESC,id DESC);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_assignments_user_device ON device_user_assignments(user_id,device_id);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_fuel_device_received_id ON fuel_readings(device_id,received_at DESC,id DESC);
