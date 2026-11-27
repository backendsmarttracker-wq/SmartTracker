package com.trackpro.repository;

import com.trackpro.model.FuelDetection;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;

public interface FuelDetectionRepository extends JpaRepository<FuelDetection,UUID> {
    boolean existsByReadingId(UUID readingId);
    @Query("SELECT e FROM FuelDetection e WHERE e.device.id=:id AND e.eventTime<=:at AND e.lastSampleAt>=:at")
    List<FuelDetection> covering(@org.springframework.data.repository.query.Param("id") UUID id,@org.springframework.data.repository.query.Param("at") Instant at,Pageable page);
    @Query("SELECT e FROM FuelDetection e WHERE e.device.id=:id AND e.status='PENDING' AND e.eventTime<=:at ORDER BY e.eventTime DESC")
    List<FuelDetection> pendingBefore(@org.springframework.data.repository.query.Param("id") UUID id,@org.springframework.data.repository.query.Param("at") Instant at,Pageable page);
    Optional<FuelDetection> findTopByDeviceIdAndStatusOrderByEventTimeDesc(UUID id,String status);
    @Query("SELECT e FROM FuelDetection e WHERE e.device.id=:id AND e.reviewedAt IS NULL AND e.eventTime<=:to AND e.eventTime>=:from ORDER BY e.eventTime,e.id")
    List<FuelDetection> automaticInWindow(@org.springframework.data.repository.query.Param("id") UUID id,@org.springframework.data.repository.query.Param("from") Instant from,@org.springframework.data.repository.query.Param("to") Instant to,Pageable page);
    @Query("SELECT e FROM FuelDetection e WHERE e.device.id IN :ids AND e.eventTime>=:from AND e.eventTime<:to ORDER BY e.eventTime DESC,e.id")
    List<FuelDetection> period(@org.springframework.data.repository.query.Param("ids") List<UUID> ids,@org.springframework.data.repository.query.Param("from") Instant from,@org.springframework.data.repository.query.Param("to") Instant to,Pageable page);
}
