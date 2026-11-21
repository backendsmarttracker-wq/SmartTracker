package com.trackpro.repository;
import com.trackpro.model.LocationShareEntity;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
public interface LocationShareRepository extends JpaRepository<LocationShareEntity, UUID> {
    Optional<LocationShareEntity> findByTokenHash(String tokenHash);
    List<LocationShareEntity> findByDeviceIdOrderByCreatedAtDesc(UUID deviceId);
}
