package com.trackpro.ai.insight;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FleetInsightRepository extends JpaRepository<FleetInsight, UUID> {
    @Query("SELECT i FROM FleetInsight i WHERE i.entityId IN :ids AND i.entityType='VEHICLE' AND i.category<>'MAINTENANCE' AND i.status IN ('ACTIVE','ACKNOWLEDGED') ORDER BY i.id")
    List<FleetInsight> findEngineOpen(@Param("ids") java.util.Collection<UUID> ids,Pageable pageable);
    /** Open insights first, then the most recently resolved ones; history grows without bound, the dashboard reads a window. */
    @Query("SELECT i FROM FleetInsight i WHERE (:globalScope=true OR i.organisationId IN :accounts OR (:personal=true AND i.organisationId IS NULL AND i.userId=:actor)) ORDER BY CASE WHEN i.status IN ('ACTIVE','ACKNOWLEDGED') THEN 0 ELSE 1 END,i.updatedAt DESC,i.id")
    List<FleetInsight> canonical(@Param("globalScope") boolean global,@Param("accounts") java.util.Collection<UUID> accounts,@Param("personal") boolean personal,@Param("actor") UUID actor,Pageable pageable);
    @Query("select i from FleetInsight i where (:root=true or (:orgId is not null and i.organisationId=:orgId) or (:orgId is null and i.userId=:userId)) and (:filterOrgs=false or i.organisationId in :organisationIds) order by i.updatedAt desc")
    List<FleetInsight> findForTenantScope(@Param("root") boolean root,@Param("userId") UUID userId,@Param("orgId") UUID orgId,@Param("filterOrgs") boolean filterOrgs,@Param("organisationIds") List<UUID> organisationIds,Pageable pageable);
    @Query("select i from FleetInsight i where i.dedupeKey=:key and ((:orgId is not null and i.organisationId=:orgId) or (:orgId is null and i.userId=:userId)) and i.status in ('ACTIVE','ACKNOWLEDGED')")
    Optional<FleetInsight> findOpen(@Param("key") String key, @Param("userId") UUID userId, @Param("orgId") UUID orgId);
    @Query("select i from FleetInsight i where ((:orgId is not null and i.organisationId=:orgId) or (:orgId is null and i.userId=:userId)) order by i.updatedAt desc")
    List<FleetInsight> findForScope(@Param("userId") UUID userId, @Param("orgId") UUID orgId, Pageable pageable);
    @Query("select i from FleetInsight i where i.id=:id and ((:orgId is not null and i.organisationId=:orgId) or (:orgId is null and i.userId=:userId))")
    Optional<FleetInsight> findAccessible(@Param("id") UUID id, @Param("userId") UUID userId, @Param("orgId") UUID orgId);
}
