CREATE TABLE platform_settings (
    setting_key VARCHAR(80) PRIMARY KEY,
    payload TEXT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0
);
