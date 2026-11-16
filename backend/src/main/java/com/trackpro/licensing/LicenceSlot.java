package com.trackpro.licensing;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name="licence_slots",indexes={@Index(name="idx_licence_slots_pack",columnList="pack_id"),@Index(name="idx_licence_slots_mint",columnList="mint_pack_id")})
public class LicenceSlot {
    @Id UUID id;
    @Column(name="pack_id",nullable=false) UUID packId;
    @Column(name="mint_pack_id",nullable=false) UUID mintPackId;
    @Column(name="device_id",unique=true) UUID deviceId;
    @Column(name="remaining_seconds",nullable=false) long remainingSeconds;
    @Column(name="expires_at") Instant expiresAt;
    @Column(name="assigned_at") Instant assignedAt;
    @Column(name="auto_renew_attempted_at") Instant autoRenewAttemptedAt;
}
