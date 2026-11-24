package com.trackpro.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.*;

/** Durable email intent for the extra recipients named on an alert rule; mirrors the per-user delivery outbox. */
@Entity @Table(name="alert_rule_email_deliveries",indexes=@Index(name="idx_alert_rule_email_due",columnList="status,next_attempt"))
@IdClass(AlertRuleEmailDelivery.Key.class)
public class AlertRuleEmailDelivery {
    @Id @Column(name="alert_id") UUID alertId;
    @Id @Column(nullable=false,length=320) String recipient;
    @Column(name="rule_id",nullable=false) UUID ruleId;
    @Column(nullable=false,length=200) String subject;
    @Column(name="message_text",nullable=false,columnDefinition="text") String messageText;
    @Column(nullable=false,length=20) String status;
    @Column(nullable=false) int attempts;
    @Column(name="next_attempt") Instant nextAttempt;
    @Column(name="lease_until") Instant leaseUntil;
    @Column(name="lease_token") UUID leaseToken;
    @Column(name="provider_id",length=160) String providerId;
    @Column(name="last_error",length=160) String lastError;
    @Column(name="created_at",nullable=false) Instant createdAt;
    @Column(name="updated_at",nullable=false) Instant updatedAt;
    public static class Key implements java.io.Serializable {
        public UUID alertId;public String recipient;
        public Key(){}
        @Override public boolean equals(Object other){return other instanceof Key key&&Objects.equals(alertId,key.alertId)&&Objects.equals(recipient,key.recipient);}
        @Override public int hashCode(){return Objects.hash(alertId,recipient);}
    }
}
