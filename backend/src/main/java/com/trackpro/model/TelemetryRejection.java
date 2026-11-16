package com.trackpro.model;

import jakarta.persistence.*;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Bounded per-tracker counter of records quarantined from acknowledged packets (one row per reason). */
@Entity
@Table(name="telemetry_rejections")
@IdClass(TelemetryRejection.Key.class)
public class TelemetryRejection {
    @Id @Column(name="device_id",nullable=false) private UUID deviceId;
    @Id @Column(name="reason",nullable=false,length=64) private String reason;
    @Column(name="rejected_count",nullable=false) private long rejectedCount;
    @Column(name="first_rejected_at",nullable=false) private Instant firstRejectedAt;
    @Column(name="last_rejected_at",nullable=false) private Instant lastRejectedAt;
    @Column(name="last_event_time") private Instant lastEventTime;

    public UUID getDeviceId(){return deviceId;}
    public String getReason(){return reason;}
    public long getRejectedCount(){return rejectedCount;}
    public Instant getFirstRejectedAt(){return firstRejectedAt;}
    public Instant getLastRejectedAt(){return lastRejectedAt;}
    public Instant getLastEventTime(){return lastEventTime;}

    public static class Key implements Serializable {
        private UUID deviceId;private String reason;
        public Key(){}
        public Key(UUID deviceId,String reason){this.deviceId=deviceId;this.reason=reason;}
        @Override public boolean equals(Object other){return other instanceof Key key&&Objects.equals(deviceId,key.deviceId)&&Objects.equals(reason,key.reason);}
        @Override public int hashCode(){return Objects.hash(deviceId,reason);}
    }
}
