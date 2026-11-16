CREATE TABLE mettax_commands (
    id UUID PRIMARY KEY,
    device_id UUID NOT NULL REFERENCES devices(id),
    command VARCHAR(255) NOT NULL,
    message_id INTEGER NOT NULL,
    sequence INTEGER NOT NULL,
    status VARCHAR(255) NOT NULL,
    arguments TEXT,
    response TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_mettax_commands_device_created ON mettax_commands(device_id, created_at DESC);
CREATE INDEX idx_mettax_commands_pending ON mettax_commands(status, created_at);
