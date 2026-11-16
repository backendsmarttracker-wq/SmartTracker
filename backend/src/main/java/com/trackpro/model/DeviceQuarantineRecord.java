package com.trackpro.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="device_quarantine")
public class DeviceQuarantineRecord {
    @Id private UUID id;
    @Column(nullable=false,unique=true,length=32) private String imei;
    @Column(nullable=false,length=16) private String state;
    @Column(name="first_seen_at",nullable=false) private Instant firstSeenAt;
    @Column(name="last_seen_at",nullable=false) private Instant lastSeenAt;
    private Instant reviewedAt;
    private UUID reviewedBy;
    private UUID deviceId;
    @Column(length=1000) private String reviewNote;
}
