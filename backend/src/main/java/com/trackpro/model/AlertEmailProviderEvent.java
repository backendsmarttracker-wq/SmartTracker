package com.trackpro.model;

import jakarta.persistence.*;
import java.time.Instant;

/** Retains final callback state even when a callback arrives before the send response is committed. */
@Entity @Table(name="alert_email_provider_events")
public class AlertEmailProviderEvent {
    @Id @Column(name="provider_id",length=160) String providerId;
    @Column(nullable=false,length=20) String state;
    @Column(nullable=false) int precedence;
    @Column(name="updated_at",nullable=false) Instant updatedAt;
}
