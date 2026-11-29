package com.trackpro.model;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;
@Entity @Table(name = "location_shares")
public class LocationShareEntity {
    @Id @UuidGenerator public UUID id;
    @Column(name = "device_id", nullable = false) public UUID deviceId;
    @Column(name = "organisation_id", nullable = false) public UUID organisationId;
    @Column(name = "created_by", nullable = false) public UUID createdBy;
    @Column(name = "token_hash", nullable = false, unique = true, length = 64) public String tokenHash;
    @Column(name = "expires_at", nullable = false) public Instant expiresAt;
    @Column(name = "created_at", nullable = false) public Instant createdAt = Instant.now();
    @Column(name = "revoked_at") public Instant revokedAt;
    @Column(name = "share_type", nullable = false, length = 10) public String shareType = "LIVE";
    @Column(name = "starts_at") public Instant startsAt;
    @Column(name = "label", length = 80) public String label;
    @Column(name = "snap_latitude") public Double snapLatitude;
    @Column(name = "snap_longitude") public Double snapLongitude;
    @Column(name = "snap_recorded_at") public Instant snapRecordedAt;
    @Column(name = "show_name", nullable = false) public boolean showName;
    @Column(name = "show_plate", nullable = false) public boolean showPlate;
    @Column(name = "show_speed", nullable = false) public boolean showSpeed;
    @Column(name = "show_address", nullable = false) public boolean showAddress;
}
