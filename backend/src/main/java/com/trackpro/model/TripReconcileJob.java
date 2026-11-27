package com.trackpro.model;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
@Entity @Table(name="trip_reconcile_jobs")
public class TripReconcileJob {
    @Id @Column(name="device_id") public UUID deviceId;
    @Column(name="from_time",nullable=false) public Instant fromTime;
    @Column(name="cursor_time") public Instant cursorTime;
    @Column(name="cursor_id") public UUID cursorId;
    @Column(name="state_json",columnDefinition="TEXT") public String stateJson;
    @Column(nullable=false) public boolean completed;
    @Column(name="last_attempt_at") public Instant lastAttemptAt;
    @Column(name="last_error",length=160) public String lastError;
}
