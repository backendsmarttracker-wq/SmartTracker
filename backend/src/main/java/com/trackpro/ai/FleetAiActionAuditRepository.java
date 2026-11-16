package com.trackpro.ai;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FleetAiActionAuditRepository extends JpaRepository<FleetAiActionAudit, UUID> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<FleetAiActionAudit> findByIdAndUserId(UUID id, UUID userId);
    Page<FleetAiActionAudit> findByOrganisationIdOrderByCreatedAtDesc(UUID organisationId, Pageable pageable);
}
