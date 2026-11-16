package com.trackpro.licensing;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name="licence_packs")
public class LicencePack {
    @Id UUID id;
    @Column(name="organisation_id",nullable=false) UUID organisationId;
    @Column(name="source_pack_id") UUID sourcePackId;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=32) LicencePlan plan;
    @Column(name="duration_seconds",nullable=false) long durationSeconds;
    @Column(nullable=false) boolean revoked;
    @Column(name="created_by",nullable=false) UUID createdBy;
    @Column(name="created_at",nullable=false) Instant createdAt;
}
