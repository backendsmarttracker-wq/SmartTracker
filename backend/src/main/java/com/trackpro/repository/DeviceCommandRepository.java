package com.trackpro.repository;

import com.trackpro.model.DeviceCommand;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeviceCommandRepository extends JpaRepository<DeviceCommand, UUID> {
    List<DeviceCommand> findByDeviceIdOrderByCreatedAtDesc(UUID deviceId, Pageable page);
    List<DeviceCommand> findByDeviceIdAndStatusOrderByCreatedAtDesc(UUID deviceId, String status, Pageable page);
}
