CREATE TABLE tracking_intake_diagnostics (
    device_id uuid NOT NULL REFERENCES devices(id),
    source varchar(16) NOT NULL,
    captured_at timestamp with time zone,
    received_at timestamp with time zone NOT NULL,
    observations bigint NOT NULL DEFAULT 1,
    raw_payload text,
    PRIMARY KEY(device_id,source)
);
