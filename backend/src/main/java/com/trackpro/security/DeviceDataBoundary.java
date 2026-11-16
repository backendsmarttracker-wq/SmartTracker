package com.trackpro.security;

/** Current-account reads cannot include measurements captured before an explicit ownership transfer. */
public final class DeviceDataBoundary {
    private DeviceDataBoundary(){}
    public static final String LOCATION="EXISTS (SELECT 1 FROM devices scope_device WHERE scope_device.id=device_id AND (scope_device.data_visible_from IS NULL OR recorded_at>=scope_device.data_visible_from))";
    public static final String EVENT="EXISTS (SELECT 1 FROM devices scope_device WHERE scope_device.id=device_id AND (scope_device.data_visible_from IS NULL OR event_time>=scope_device.data_visible_from))";
    public static final String ALERT="EXISTS (SELECT 1 FROM devices scope_device WHERE scope_device.id=device_id AND (scope_device.data_visible_from IS NULL OR alert_time>=scope_device.data_visible_from))";
    /** Camera command history: created_at is timestamptz while the boundary is a UTC timestamp, so the comparison is explicit about the zone.
     *  Hibernate qualifies the bare outer columns (device_id, created_at) with the entity alias; raw SQL must qualify them itself because devices also has created_at. */
    public static final String COMMAND="EXISTS (SELECT 1 FROM devices scope_device WHERE scope_device.id=device_id AND (scope_device.data_visible_from IS NULL OR created_at>=(scope_device.data_visible_from AT TIME ZONE 'UTC')))";
    public static final String TRIP="EXISTS (SELECT 1 FROM devices scope_device WHERE scope_device.id=device_id AND (scope_device.data_visible_from IS NULL OR started_at>=scope_device.data_visible_from))";
}
