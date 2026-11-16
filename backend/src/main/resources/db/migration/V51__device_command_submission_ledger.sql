CREATE TABLE device_command_attempts (
    id uuid PRIMARY KEY,
    -- Stable evidence identifiers survive removal of the operational account/device rows.
    actor_id uuid NOT NULL,
    device_id uuid NOT NULL,
    action varchar(20) NOT NULL,
    status varchar(20) NOT NULL,
    message_id varchar(160),
    created_at timestamp NOT NULL,
    updated_at timestamp NOT NULL
);
CREATE INDEX idx_device_command_history ON device_command_attempts(device_id,created_at DESC,id);
