package com.trackpro.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name="webhook_receipts")
public class WebhookReceipt {
    @EmbeddedId private Key id;
    @Column(name="payload_hash",nullable=false,length=64) private String payloadHash;
    @Column(name="received_at",nullable=false) private Instant receivedAt;
    @Embeddable public static class Key implements java.io.Serializable {
        @Column(length=32) private String provider;
        @Column(name="event_id",length=200) private String eventId;
        public Key(){}
        @Override public boolean equals(Object other){return other instanceof Key key&&Objects.equals(provider,key.provider)&&Objects.equals(eventId,key.eventId);}
        @Override public int hashCode(){return Objects.hash(provider,eventId);}
    }
}
