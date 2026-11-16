package com.trackpro.repository;

import com.trackpro.model.RouteDefinitionEntity;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RouteDefinitionRepository extends JpaRepository<RouteDefinitionEntity, UUID> {
    @Query("select r from RouteDefinitionEntity r where r.createdBy.id = :userId or r.organisation.id = :orgId order by r.createdAt desc")
    List<RouteDefinitionEntity> findAccessible(@Param("userId") UUID userId, @Param("orgId") UUID orgId);

    @Query("select r from RouteDefinitionEntity r where r.id = :id and (r.createdBy.id = :userId or r.organisation.id = :orgId)")
    Optional<RouteDefinitionEntity> findAccessibleById(@Param("id") UUID id, @Param("userId") UUID userId, @Param("orgId") UUID orgId);
}
