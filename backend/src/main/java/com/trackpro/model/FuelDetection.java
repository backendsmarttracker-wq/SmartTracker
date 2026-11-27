package com.trackpro.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name="fuel_detections")
@org.hibernate.annotations.SQLRestriction(com.trackpro.security.DeviceDataBoundary.EVENT)
public class FuelDetection {
    @Id public UUID id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="device_id") public DeviceEntity device;
    @Column(name="organisation_id",nullable=false) public UUID organisationId;
    @Column(name="reading_id",nullable=false,unique=true) public UUID readingId;
    @Column(name="event_time",nullable=false) public Instant eventTime;
    @Column(name="last_sample_at",nullable=false) public Instant lastSampleAt;
    @Column(name="stable_since",nullable=false) public Instant stableSince;
    @Column(name="before_liters",nullable=false) public double beforeLiters;
    @Column(name="after_liters",nullable=false) public double afterLiters;
    @Column(name="volume_liters",nullable=false) public double volumeLiters;
    @Column(name="detected_liters",nullable=false) public double detectedLiters;
    @Column(name="event_type",nullable=false,length=12) public String eventType;
    @Column(nullable=false,length=12) public String status;
    @Column(name="evidence_count",nullable=false) public int evidenceCount;
    @Column(name="coverage_gap",nullable=false) public boolean coverageGap;
    @Column(nullable=false) public boolean stationary;
    @Column(name="driving_samples",nullable=false) public int drivingSamples;
    @Column(nullable=false,length=240) public String reason;
    @Column(name="reviewed_by") public UUID reviewedBy;
    @Column(name="reviewed_at") public Instant reviewedAt;
    @Column(name="baseline_at") public Instant baselineAt;
    public Double latitude;
    public Double longitude;
    @Column(name="location_time") public Instant locationTime;
    @Column(name="trusted_zone",length=200) public String trustedZone;
}
