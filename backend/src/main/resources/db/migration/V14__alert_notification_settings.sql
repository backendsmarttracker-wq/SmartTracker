CREATE TABLE IF NOT EXISTS alert_notification_settings (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    alert_key VARCHAR(80) NOT NULL,
    alert_title VARCHAR(160) NOT NULL,
    sub_user_name VARCHAR(160) NOT NULL DEFAULT 'all',
    vehicle_group_name VARCHAR(160) NOT NULL DEFAULT 'all',
    web_notifications BOOLEAN NOT NULL DEFAULT TRUE,
    sound_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    mobile_app_notifications BOOLEAN NOT NULL DEFAULT TRUE,
    email_notifications BOOLEAN NOT NULL DEFAULT FALSE,
    trips_only BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT now(),
    updated_at TIMESTAMP NOT NULL DEFAULT now(),
    CONSTRAINT uq_alert_notification_settings_user_key UNIQUE (user_id, alert_key)
);

CREATE TABLE IF NOT EXISTS alert_notification_setting_vehicles (
    setting_id UUID NOT NULL REFERENCES alert_notification_settings(id) ON DELETE CASCADE,
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    PRIMARY KEY (setting_id, device_id)
);

CREATE INDEX IF NOT EXISTS idx_alert_notification_settings_user
    ON alert_notification_settings(user_id);

CREATE INDEX IF NOT EXISTS idx_alert_notification_setting_vehicles_device
    ON alert_notification_setting_vehicles(device_id);
