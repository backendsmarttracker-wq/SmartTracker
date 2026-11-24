package com.trackpro.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** Open (or dead) alert-rule evaluation work for one live telemetry record. Finished jobs are deleted. */
@Entity
@Table(name="telemetry_alert_jobs")
public class TelemetryAlertJob {
    @Id @Column(name="event_id",nullable=false) private UUID eventId;
    @Column(name="device_id",nullable=false) private UUID deviceId;
    @Column(name="received_at",nullable=false) private Instant receivedAt;
    @Column(name="event_time",nullable=false) private Instant eventTime;
    @Column(name="status",nullable=false,length=16) private String status="PENDING";
    @Column(name="attempts",nullable=false) private int attempts;
    @Column(name="next_attempt") private Instant nextAttempt;
    @Column(name="last_error",length=100) private String lastError;
    /** Late (historical) record: only its device alarms are evaluated, never position-derived rules. */
    @Column(name="alarm_only",nullable=false) private boolean alarmOnly;

    protected TelemetryAlertJob(){}
    public TelemetryAlertJob(TelemetryEvent event){
        eventId=event.getId();deviceId=event.getDevice().getId();receivedAt=event.getReceivedAt();eventTime=event.getEventTime();nextAttempt=receivedAt;
    }
    public TelemetryAlertJob(TelemetryEvent event,boolean alarmOnly){this(event);this.alarmOnly=alarmOnly;}
    public boolean isAlarmOnly(){return alarmOnly;}
    public UUID getEventId(){return eventId;}
    public UUID getDeviceId(){return deviceId;}
    public String getStatus(){return status;}
    public int getAttempts(){return attempts;}
    public Instant getNextAttempt(){return nextAttempt;}
}
