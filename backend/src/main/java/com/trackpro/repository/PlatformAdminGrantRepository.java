package com.trackpro.repository;

import com.trackpro.model.PlatformAdminGrant;
import com.trackpro.security.PlatformCapability;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlatformAdminGrantRepository extends JpaRepository<PlatformAdminGrant,UUID> {
    List<PlatformAdminGrant> findByUserIdAndCapability(UUID userId,PlatformCapability capability);
    List<PlatformAdminGrant> findByUserId(UUID userId);
    void deleteByUserId(UUID userId);
}
