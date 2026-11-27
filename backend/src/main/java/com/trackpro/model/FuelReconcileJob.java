package com.trackpro.model;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
@Entity @Table(name="fuel_reconcile_jobs")
public class FuelReconcileJob {
    @Id @Column(name="sensor_id") public UUID sensorId;
    @Column(name="from_time",nullable=false) public Instant fromTime;
    @Column(name="cursor_time") public Instant cursorTime;
    @Column(name="cursor_id") public UUID cursorId;
    @Column(nullable=false) public boolean completed;
    @Column(name="last_attempt_at") public Instant lastAttemptAt;
    @Column(name="last_error",length=160) public String lastError;
}
