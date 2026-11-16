package com.trackpro.repository;

import com.trackpro.model.DashcamEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DashcamEventRepository extends JpaRepository<DashcamEvent, UUID> {
    interface VideoTotals { UUID getDeviceId();long getEventCount();long getCriticalCount();long getAvailableClips();long getPendingClips(); }
    @Query("SELECT e.device.id AS deviceId,count(e) AS eventCount,sum(CASE WHEN upper(e.severity)='CRITICAL' THEN 1 ELSE 0 END) AS criticalCount,sum(CASE WHEN e.clipUrl IS NOT NULL AND trim(e.clipUrl)<>'' THEN 1 ELSE 0 END) AS availableClips,sum(CASE WHEN e.clipUrl IS NULL OR trim(e.clipUrl)='' THEN 1 ELSE 0 END) AS pendingClips FROM DashcamEvent e WHERE e.device.id IN :ids AND e.eventTime>=:from AND e.eventTime<:to GROUP BY e.device.id ORDER BY e.device.id")
    List<VideoTotals> reportAnalytics(@Param("ids") List<UUID> ids,@Param("from") Instant from,@Param("to") Instant to);
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths={"device","device.organisation","device.gatewayDevice"})
    @Query("SELECT e FROM DashcamEvent e WHERE e.device.id IN :ids AND e.eventTime>=:from AND e.eventTime<:to ORDER BY e.eventTime DESC,e.id")
    List<DashcamEvent> reportEvents(@Param("ids") List<UUID> ids,@Param("from") Instant from,@Param("to") Instant to,Pageable pageable);
    List<DashcamEvent> findByDeviceIdInAndEventTimeGreaterThanEqualAndEventTimeLessThanOrderByEventTimeDesc(List<UUID> deviceIds, Instant from, Instant to);

    java.util.Optional<DashcamEvent> findFirstByDeviceIdOrderByEventTimeDesc(UUID deviceId);

    Page<DashcamEvent> findByDeviceIdOrderByEventTimeDesc(UUID deviceId, Pageable pageable);

    @Query("select d from DashcamEvent d where d.device.id = :deviceId and d.eventTime between :from and :to order by d.eventTime desc")
    List<DashcamEvent> findHistory(@Param("deviceId") UUID deviceId,
                                   @Param("from") Instant from,
                                   @Param("to") Instant to);
}
