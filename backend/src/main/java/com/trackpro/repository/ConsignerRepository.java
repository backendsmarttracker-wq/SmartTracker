package com.trackpro.repository;

import com.trackpro.model.Consigner;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface ConsignerRepository extends JpaRepository<Consigner, UUID>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<Consigner> {
    Page<Consigner> findByCreatedByIdAndOrganisationIsNullOrderByNameAsc(UUID userId,Pageable pageable);
    Page<Consigner> findByOrganisationIdAndActiveTrueOrderByNameAsc(UUID orgId, Pageable pageable);
    Page<Consigner> findByOrganisationIdInAndActiveTrueOrderByNameAsc(java.util.Collection<UUID> orgIds, Pageable pageable);
    Page<Consigner> findByOrganisationIsNullOrderByNameAsc(Pageable pageable);
}
