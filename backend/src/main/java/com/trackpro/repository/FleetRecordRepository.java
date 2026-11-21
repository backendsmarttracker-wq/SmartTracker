package com.trackpro.repository;

import com.trackpro.model.FleetRecord;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FleetRecordRepository extends JpaRepository<FleetRecord, UUID> {
    List<FleetRecord> findByOrganisationIdInAndRecordTypeOrderByUpdatedAtDesc(java.util.Collection<UUID> organisationIds, String recordType);
    List<FleetRecord> findByCreatedByIdAndRecordTypeOrderByUpdatedAtDesc(UUID userId,String type);
    List<FleetRecord> findByOrganisationIdAndRecordTypeOrderByUpdatedAtDesc(UUID organisationId, String recordType);
    List<FleetRecord> findByOrganisationIsNullAndCreatedByIdAndRecordTypeOrderByUpdatedAtDesc(UUID userId, String recordType);
    List<FleetRecord> findByRecordTypeOrderByUpdatedAtDesc(String recordType);
    Optional<FleetRecord> findByIdAndOrganisationId(UUID id, UUID organisationId);
    Optional<FleetRecord> findByIdAndCreatedById(UUID id, UUID userId);
}
