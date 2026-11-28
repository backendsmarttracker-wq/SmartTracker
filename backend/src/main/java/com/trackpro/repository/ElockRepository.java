package com.trackpro.repository;

import com.trackpro.model.ElockDevice;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface ElockRepository extends JpaRepository<ElockDevice, UUID>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<ElockDevice> {
    @org.springframework.data.jpa.repository.Query("select distinct e from ElockDevice e left join e.device d left join d.assignedUsers assigned where e.organisation is null and (d.owner.id=:userId or assigned.id=:userId)")
    Page<ElockDevice> findPersonal(@org.springframework.data.repository.query.Param("userId") UUID userId,Pageable pageable);
    Page<ElockDevice> findByOrganisationIdOrderByCreatedAtDesc(UUID orgId, Pageable pageable);
    Page<ElockDevice> findByOrganisationIdInOrderByCreatedAtDesc(java.util.Collection<UUID> orgIds, Pageable pageable);
    Page<ElockDevice> findByOrganisationIsNullOrderByCreatedAtDesc(Pageable pageable);
}
