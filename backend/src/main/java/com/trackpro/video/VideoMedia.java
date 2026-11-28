package com.trackpro.video;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** The catalogue survives object deletion; bytes and custody state are independently auditable. */
@Entity @Table(name="video_media")
public class VideoMedia {
    @Id public UUID id;
    @Column(name="organisation_id",nullable=false) public UUID organisationId;
    @Column(name="device_id",nullable=false) public UUID deviceId;
    @Column(name="event_id") public UUID eventId;
    @Column(name="alarm_id") public UUID alarmId;
    @Column(nullable=false,length=20) public String kind;
    @Column(name="object_key",nullable=false,length=512) public String objectKey;
    @Column(name="content_type",nullable=false,length=100) public String contentType;
    @Column(name="size_bytes",nullable=false) public long sizeBytes;
    @Column(length=64) public String sha256;
    @Column(name="captured_at") public Instant capturedAt;
    @Column(name="received_at",nullable=false) public Instant receivedAt;
    @Column(name="retention_class",nullable=false,length=12) public String retentionClass;
    @Column(name="expires_at",nullable=false) public Instant expiresAt;
    @Column(name="legal_hold",nullable=false) public boolean legalHold;
    @Column(name="deleted_at") public Instant deletedAt;
    @Column(name="delete_attempts",nullable=false) public int deleteAttempts;
    @Column(name="last_delete_error",length=160) public String lastDeleteError;
    @Column(name="next_delete_at") public Instant nextDeleteAt;
    @Column(name="upload_state",nullable=false,length=16) public String uploadState;
    @Column(name="upload_attempts",nullable=false) public int uploadAttempts;
    @Column(name="next_upload_at",nullable=false) public Instant nextUploadAt;
    @Column(name="last_upload_error",length=160) public String lastUploadError;
    @Column(name="lease_token") public UUID leaseToken;
    @Column(name="lease_until") public Instant leaseUntil;
    @Column(name="local_cleanup_pending",nullable=false) public boolean localCleanupPending;
    @Column(name="original_name",length=200) public String originalName;
    @Column(name="created_at",nullable=false) public Instant createdAt;
}
