package com.trackpro.reporting;

import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface ReportContactRepository extends JpaRepository<ReportContactEntity,UUID> {
    @Query("select c from ReportContactEntity c where (:global=true or c.organisationId in :accounts) and (:search='' or lower(c.name) like :search escape '!' or c.emailKey like :search escape '!' or lower(coalesce(c.company,'')) like :search escape '!' or lower(coalesce(c.jobTitle,'')) like :search escape '!')")
    Page<ReportContactEntity> scoped(@Param("global") boolean global,@Param("accounts") Collection<UUID> accounts,@Param("search") String search,Pageable pageable);
    @Query("select c from ReportContactEntity c where (:global=true or c.organisationId in :accounts) and c.emailKey in :keys order by c.name, c.id")
    List<ReportContactEntity> resolve(@Param("global") boolean global,@Param("accounts") Collection<UUID> accounts,@Param("keys") Collection<String> keys);
    Optional<ReportContactEntity> findByOrganisationIdAndEmailKey(UUID organisationId,String emailKey);
}
