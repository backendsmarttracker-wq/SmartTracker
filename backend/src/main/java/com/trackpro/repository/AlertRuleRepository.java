package com.trackpro.repository;

import com.trackpro.model.AlertRuleEntity;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AlertRuleRepository extends JpaRepository<AlertRuleEntity, UUID> {
    List<AlertRuleEntity> findByOrganisationIdAndEnabledTrue(UUID organisationId);
    List<AlertRuleEntity> findByOrganisationIdInOrderByOrganisationIdAscCreatedAtAscNameAsc(Collection<UUID> organisationIds);
    List<AlertRuleEntity> findByOrganisationIdInAndTypeOrderByOrganisationIdAscCreatedAtAscNameAsc(Collection<UUID> organisationIds, String type);
    boolean existsByOrganisationId(UUID organisationId);
    long countByOrganisationId(UUID organisationId);
}
