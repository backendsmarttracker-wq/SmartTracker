package com.trackpro.repository;

import com.trackpro.model.CrmEmailThread;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CrmEmailThreadRepository extends JpaRepository<CrmEmailThread, UUID> {
    Page<CrmEmailThread> findByContactEmailContainingIgnoreCaseOrSubjectContainingIgnoreCase(String email, String subject, Pageable pageable);
    Optional<CrmEmailThread> findFirstByContactEmailIgnoreCaseAndSubjectIgnoreCaseOrderByLatestMessageAtDesc(String email, String subject);
}
