package com.trackpro.video;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name="video_recorders")
public class NativeRecorder {
    @Id @Column(name="device_id") public UUID deviceId;
    @Column(name="organisation_id",nullable=false) public UUID organisationId;
    @Column(name="terminal_id",nullable=false,length=20,unique=true) public String terminalId;
    @Column(name="auth_code_encrypted",nullable=false,columnDefinition="TEXT") public String authCodeEncrypted;
    @Column(name="credential_version",nullable=false) public long credentialVersion;
    @Column(name="ownership_boundary") public Instant ownershipBoundary;
    @Column(name="enrolment_until",nullable=false) public Instant enrolmentUntil;
    @Column(name="next_sequence",nullable=false) public int nextSequence;
    @Column(name="max_video_channels") public Integer maxVideoChannels;
    @Column(columnDefinition="TEXT") public String capabilities;
    @Column(name="last_seen_at") public Instant lastSeenAt;
    @Column(name="capabilities_at") public Instant capabilitiesAt;
    @Column(name="created_at",nullable=false) public Instant createdAt;
    @Column(name="protocol_profile",nullable=false,length=20) @org.hibernate.annotations.ColumnDefault("'STANDARD'") public String protocolProfile="STANDARD";
    @Column(name="device_timezone",length=64) public String deviceTimezone;
    @Column(name="clock_offset_ms") public Long clockOffsetMs;
    @Column(name="clock_confirmed_at") public Instant clockConfirmedAt;
}
