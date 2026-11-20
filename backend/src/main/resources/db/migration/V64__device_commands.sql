-- Text commands sent to trackers over their GPRS link, with the device's reply (one row per send).
CREATE TABLE IF NOT EXISTS device_commands (
    id uuid PRIMARY KEY,
    device_id uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    actor_id uuid REFERENCES users(id) ON DELETE SET NULL,
    label varchar(80) NOT NULL,
    command_text varchar(200) NOT NULL,
    transport varchar(10) NOT NULL,
    server_flag integer,
    status varchar(16) NOT NULL,
    reply text,
    created_at timestamp with time zone NOT NULL,
    replied_at timestamp with time zone
);
CREATE INDEX IF NOT EXISTS device_commands_device_created ON device_commands (device_id, created_at DESC);
