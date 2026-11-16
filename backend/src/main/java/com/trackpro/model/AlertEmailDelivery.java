package com.trackpro.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.*;

/** Durable email intent; provider acceptance is distinct from inbox delivery. */
@Entity @Table(name="alert_email_deliveries",indexes=@Index(name="idx_alert_email_due",columnList="status,next_attempt"))
@IdClass(AlertEmailDelivery.Key.class)
public class AlertEmailDelivery {
    @Id @Column(name="alert_id") UUID alertId;
    @Id @Column(name="user_id") UUID userId;
    @Column(name="setting_id",nullable=false) UUID settingId;
    @Column(nullable=false,length=320) String recipient;
    @Column(nullable=false,length=200) String subject;
    @Column(name="message_text",nullable=false,columnDefinition="text") String messageText;
    @Column(nullable=false,length=20) String status;
    @Column(nullable=false) int attempts;
    @Column(name="next_attempt") Instant nextAttempt;
    @Column(name="lease_until") Instant leaseUntil;
    @Column(name="lease_token") UUID leaseToken;
    @Column(name="provider_id",length=160) String providerId;
    @Column(name="provider_state",length=20) String providerState;
    @Column(name="last_error",length=160) String lastError;
    @Column(name="created_at",nullable=false) Instant createdAt;
    @Column(name="updated_at",nullable=false) Instant updatedAt;
    public static class Key implements java.io.Serializable {
        public UUID alertId,userId;
        public Key(){}
        @Override public boolean equals(Object other){return other instanceof Key key&&Objects.equals(alertId,key.alertId)&&Objects.equals(userId,key.userId);}
        @Override public int hashCode(){return Objects.hash(alertId,userId);}
    }
}
