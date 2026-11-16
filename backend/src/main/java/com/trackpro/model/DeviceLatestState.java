package com.trackpro.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * Newest report per device (by capture time), maintained in the same transaction as ingestion so
 * fleet-wide reads (dashboard, live status) touch one row per device instead of searching history.
 * Ownership boundaries are applied by readers: a row captured before the device's data_visible_from
 * is treated as "no report" for the current account. Written only through DeviceLatestStateStore.
 */
@Entity
@Table(name = "device_latest_state")
public class DeviceLatestState {
    @Id @Column(name = "device_id") private UUID deviceId;
    @Column(name = "event_id", nullable = false) private UUID eventId;
    @Column(name = "event_time", nullable = false) private Instant eventTime;
    @Column(name = "received_at", nullable = false) private Instant receivedAt;
    private Double latitude;
    private Double longitude;
    @Column(name = "speed_kph") private Double speedKph;
    @Column(name = "heading_deg") private Double headingDeg;
    private Integer satellites;
    private Boolean ignition;
    @Column(name = "voltage_mv") private Integer voltageMv;
    @Column(name = "gps_fix") private Boolean gpsFix;
    protected DeviceLatestState() {}
    public UUID getDeviceId() { return deviceId; }
    public UUID getEventId() { return eventId; }
    public Instant getEventTime() { return eventTime; }
    public Instant getReceivedAt() { return receivedAt; }
}
