CREATE INDEX IF NOT EXISTS idx_alert_feed_device_time ON device_alerts(device_id, alert_time DESC, id);
CREATE INDEX IF NOT EXISTS idx_alert_feed_ack_time ON device_alerts(acknowledged, alert_time DESC);
CREATE INDEX IF NOT EXISTS idx_alert_feed_type_time ON device_alerts(alert_type, alert_time DESC);
CREATE INDEX IF NOT EXISTS idx_alert_feed_severity_time ON device_alerts(severity, alert_time DESC);
