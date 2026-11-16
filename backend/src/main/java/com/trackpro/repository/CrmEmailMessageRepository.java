package com.trackpro.repository;

import com.trackpro.model.CrmEmailMessage;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CrmEmailMessageRepository extends JpaRepository<CrmEmailMessage, UUID> {
    List<CrmEmailMessage> findByThreadIdOrderBySentAtAsc(UUID threadId);
    Optional<CrmEmailMessage> findByProviderEmailId(String providerEmailId);
    boolean existsByProviderEmailId(String providerEmailId);
}
