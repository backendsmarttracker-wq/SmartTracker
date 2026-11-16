package com.trackpro.licensing;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name="licence_operations",uniqueConstraints=@UniqueConstraint(name="uq_licence_operation_actor_key",columnNames={"actor_id","request_key"}))
public class LicenceOperation {
    @Id UUID id;
    @Column(name="actor_id",nullable=false) UUID actorId;
    @Column(name="request_key",nullable=false) UUID requestKey;
    @Column(nullable=false,length=64) String fingerprint;
    @Column(name="response_json",columnDefinition="TEXT") String responseJson;
    @Column(name="created_at",nullable=false) Instant createdAt;
}
