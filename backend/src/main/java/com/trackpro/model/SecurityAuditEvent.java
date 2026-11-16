package com.trackpro.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** Schema mapping also provides the audit table in the isolated H2 preview. */
@Entity
@Table(name="security_audit_events")
@org.hibernate.annotations.Immutable
public class SecurityAuditEvent {
    @Id private UUID id;
    @Column(name="event_type",nullable=false,length=80) private String eventType;
    @Column(name="actor_id") private UUID actorId;
    @Column(name="subject_id") private UUID subjectId;
    @Column(name="occurred_at",nullable=false) private Instant occurredAt;
    @Column(nullable=false,columnDefinition="TEXT") private String details;
}
