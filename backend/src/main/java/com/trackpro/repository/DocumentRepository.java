package com.trackpro.repository;

import com.trackpro.model.Document;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface DocumentRepository extends JpaRepository<Document, UUID>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<Document> {
    java.util.List<Document> findByFileUrl(String fileUrl);
    Page<Document> findByCreatedByIdAndOrganisationIsNullOrderByCreatedAtDesc(UUID userId,Pageable pageable);
    Page<Document> findByOrganisationIdOrderByExpiryDateAsc(UUID orgId, Pageable pageable);
    Page<Document> findByOrganisationIdInOrderByExpiryDateAsc(java.util.Collection<UUID> orgIds, Pageable pageable);
    Page<Document> findByOrganisationIsNullOrderByCreatedAtDesc(Pageable pageable);
}
