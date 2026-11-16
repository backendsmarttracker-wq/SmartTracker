package com.trackpro.repository;

import com.trackpro.model.MaintenanceRecord;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface MaintenanceRepository extends JpaRepository<MaintenanceRecord, UUID> {
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths={"organisation","device","device.organisation","createdBy"})
    @org.springframework.data.jpa.repository.Query("SELECT m FROM MaintenanceRecord m WHERE m.id IN :ids")
    java.util.List<MaintenanceRecord> findInsightRows(@org.springframework.data.repository.query.Param("ids") java.util.Collection<UUID> ids);
    @org.springframework.data.jpa.repository.Query("select m from MaintenanceRecord m where (:root=true or m.organisation.id=:orgId or (m.organisation is null and m.createdBy.id=:userId)) and (m.device.id in :deviceIds or (m.device is null and (:filterOrgs=false or m.organisation.id in :organisationIds))) order by m.dueDate asc")
    java.util.List<MaintenanceRecord> findForAiScope(@org.springframework.data.repository.query.Param("root") boolean root,@org.springframework.data.repository.query.Param("userId") UUID userId,@org.springframework.data.repository.query.Param("orgId") UUID orgId,@org.springframework.data.repository.query.Param("deviceIds") java.util.List<UUID> deviceIds,@org.springframework.data.repository.query.Param("filterOrgs") boolean filterOrgs,@org.springframework.data.repository.query.Param("organisationIds") java.util.List<UUID> organisationIds,Pageable pageable);
    @org.springframework.data.jpa.repository.Query("select m from MaintenanceRecord m where m.dueDate <= :cutoff and m.status not in ('DONE','COMPLETED','CANCELLED') and (:root = true or m.organisation.id = :orgId or (m.organisation is null and m.createdBy.id = :userId)) order by m.dueDate asc")
    java.util.List<MaintenanceRecord> attention(@org.springframework.data.repository.query.Param("root") boolean root,@org.springframework.data.repository.query.Param("orgId") UUID orgId,@org.springframework.data.repository.query.Param("userId") UUID userId,@org.springframework.data.repository.query.Param("cutoff") java.time.LocalDate cutoff);
    @org.springframework.data.jpa.repository.Query("select m from MaintenanceRecord m where m.createdAt >= :from and m.createdAt < :to and (:root = true or m.organisation.id = :orgId or (m.organisation is null and m.createdBy.id = :userId)) order by m.createdAt desc")
    java.util.List<MaintenanceRecord> reportHistory(@org.springframework.data.repository.query.Param("root") boolean root,@org.springframework.data.repository.query.Param("orgId") UUID orgId,@org.springframework.data.repository.query.Param("userId") UUID userId,@org.springframework.data.repository.query.Param("from") java.time.Instant from,@org.springframework.data.repository.query.Param("to") java.time.Instant to);
    Page<MaintenanceRecord> findByOrganisationIdOrderByDueDateAsc(UUID orgId, Pageable pageable);
    Page<MaintenanceRecord> findByOrganisationIsNullOrderByCreatedAtDesc(Pageable pageable);
    Page<MaintenanceRecord> findByCreatedByIdAndOrganisationIsNullOrderByCreatedAtDesc(UUID userId, Pageable pageable);
}
