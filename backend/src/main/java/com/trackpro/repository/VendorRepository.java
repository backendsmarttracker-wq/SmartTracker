package com.trackpro.repository;

import com.trackpro.model.Vendor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface VendorRepository extends JpaRepository<Vendor, UUID>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<Vendor> {
    Page<Vendor> findByCreatedByIdAndOrganisationIsNullOrderByNameAsc(UUID userId,Pageable pageable);
    Page<Vendor> findByOrganisationIdAndActiveTrueOrderByNameAsc(UUID orgId, Pageable pageable);
    Page<Vendor> findByOrganisationIdInAndActiveTrueOrderByNameAsc(java.util.Collection<UUID> orgIds, Pageable pageable);
    Page<Vendor> findByOrganisationIsNullOrderByNameAsc(Pageable pageable);
}
