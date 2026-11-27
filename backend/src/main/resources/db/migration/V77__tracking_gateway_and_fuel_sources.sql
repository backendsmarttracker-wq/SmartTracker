-- One selected intake per tracker. Gateway history remains independently recoverable.
CREATE TABLE tracking_gateway_devices (
    device_id uuid PRIMARY KEY REFERENCES devices(id),
    provider_device_id bigint NOT NULL UNIQUE CHECK (provider_device_id > 0),
    enabled boolean NOT NULL DEFAULT false,
    effective_from timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    position_cursor bigint NOT NULL DEFAULT 0,
    audit_cursor bigint NOT NULL DEFAULT 0,
    last_success_at timestamp with time zone,
    last_attempt_at timestamp with time zone,
    last_error varchar(80),
    updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE tracking_gateway_receipts (
    device_id uuid NOT NULL REFERENCES devices(id),
    position_id bigint NOT NULL,
    event_time timestamp with time zone NOT NULL,
    received_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    outcome varchar(32) NOT NULL,
    PRIMARY KEY(device_id,position_id)
);
CREATE INDEX tracking_gateway_receipts_received_idx ON tracking_gateway_receipts(received_at);
CREATE TABLE fuel_sources (
    sensor_id uuid PRIMARY KEY REFERENCES devices(id),
    gateway_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    source_type varchar(16) NOT NULL CHECK(source_type IN ('ANALOG','RS485','BLE','CAN','OBD','DIRECT')),
    attribute_key varchar(80) NOT NULL,
    unit varchar(12) NOT NULL CHECK(unit IN ('raw','percent','liters')),
    scale double precision NOT NULL DEFAULT 1,
    value_offset double precision NOT NULL DEFAULT 0,
    effective_from timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(gateway_id,attribute_key)
);
CREATE INDEX fuel_sources_gateway_idx ON fuel_sources(gateway_id);
CREATE TABLE gateway_sensor_samples (
    device_id uuid PRIMARY KEY REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    position_id bigint NOT NULL,
    event_time timestamp with time zone NOT NULL,
    received_at timestamp with time zone NOT NULL,
    attributes text NOT NULL
);
