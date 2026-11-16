CREATE TABLE device_user_assignments (
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    PRIMARY KEY (device_id, user_id)
);

CREATE INDEX idx_device_user_assignments_user_id
    ON device_user_assignments(user_id);

INSERT INTO device_user_assignments (device_id, user_id)
SELECT id, owner_user_id
FROM devices
WHERE owner_user_id IS NOT NULL
ON CONFLICT DO NOTHING;
