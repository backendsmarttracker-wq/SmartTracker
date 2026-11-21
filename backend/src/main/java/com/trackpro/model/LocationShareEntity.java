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
}
