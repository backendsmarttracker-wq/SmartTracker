package com.trackpro.model;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** Stores submission evidence, never command plaintext or credentials. */
@Entity @Table(name="device_command_attempts")
public class DeviceCommandAttempt {
    @Id UUID id;
    @Column(name="actor_id",nullable=false) UUID actorId;
    @Column(name="device_id",nullable=false) UUID deviceId;
    @Column(nullable=false,length=20) String action;
    @Column(nullable=false,length=20) String status;
    @Column(name="message_id",length=160) String messageId;
    @Column(name="created_at",nullable=false) Instant createdAt;
    @Column(name="updated_at",nullable=false) Instant updatedAt;
}
