package com.trackpro.licensing;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name="licence_policies")
public class LicencePolicy {
    @Id @Column(name="organisation_id") UUID organisationId;
    @Column(name="grace_days",nullable=false) int graceDays;
    @Column(name="auto_renew",nullable=false) boolean autoRenew;
    @Column(name="lead_days",nullable=false) int leadDays;
    @Column(name="authorised_by") UUID authorisedBy;
    @Column(name="token_version",nullable=false) long tokenVersion;
    @Column(name="updated_at",nullable=false) Instant updatedAt;
}
