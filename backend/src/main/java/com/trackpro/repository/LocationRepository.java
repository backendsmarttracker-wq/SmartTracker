package com.trackpro.repository;

import com.trackpro.model.LocationEntity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LocationRepository extends JpaRepository<LocationEntity, UUID> {
    Optional<LocationEntity> findTopByDeviceIdOrderByRecordedAtDesc(UUID deviceId);

    @Query("""
            select l
            from LocationEntity l
            where l.device.id = :deviceId
              and l.recordedAt >= :from
              and l.recordedAt <= :to
            order by l.recordedAt asc
            """)
    List<LocationEntity> findHistory(
            @Param("deviceId") UUID deviceId,
            @Param("from") Instant from,
            @Param("to") Instant to, org.springframework.data.domain.Pageable pageable
    );

    @Query("""
            select l
            from LocationEntity l
            where l.device.id in :deviceIds
              and not exists (
                select l2.id
                from LocationEntity l2
                where l2.device.id = l.device.id AND (l2.recordedAt>l.recordedAt OR (l2.recordedAt=l.recordedAt AND l2.id>l.id))
              )
            """)
    List<LocationEntity> findLatestForDevices(@Param("deviceIds") List<UUID> deviceIds);
}
