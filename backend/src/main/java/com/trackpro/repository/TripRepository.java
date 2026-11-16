package com.trackpro.repository;

import com.trackpro.model.TripEntity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;

public interface TripRepository extends JpaRepository<TripEntity, UUID> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT t FROM TripEntity t WHERE t.id=:id")
    Optional<TripEntity> findLockedById(@org.springframework.data.repository.query.Param("id") UUID id);
    @org.springframework.data.jpa.repository.Query("SELECT t FROM TripEntity t WHERE t.status='IN_PROGRESS' AND (t.lastLocationAt<:inactive OR t.stationarySince<=:stationary) ORDER BY t.id")
    List<TripEntity> closureCandidates(@org.springframework.data.repository.query.Param("inactive") Instant inactive,@org.springframework.data.repository.query.Param("stationary") Instant stationary,Pageable pageable);
    interface TripCount {
        UUID getDeviceId();
        Long getTripCount();
    }

    @org.springframework.data.jpa.repository.Query("select t.device.id as deviceId, count(t) as tripCount from TripEntity t where t.device.id in :deviceIds and t.startedAt >= :from and t.startedAt < :to group by t.device.id")
    List<TripCount> countForDevicesInPeriod(
            @org.springframework.data.repository.query.Param("deviceIds") List<UUID> deviceIds,
            @org.springframework.data.repository.query.Param("from") Instant from,
            @org.springframework.data.repository.query.Param("to") Instant to);

    Optional<TripEntity> findFirstByDeviceIdAndStatusOrderByStartedAtDesc(UUID deviceId, String status);

    List<TripEntity> findByStatusAndLastLocationAtBefore(String status, Instant lastLocationAt);

    List<TripEntity> findByDriverIdAndStatusOrderByStartedAtDesc(UUID driverId, String status);

    List<TripEntity> findByDriverIdAndStatusAndStartedAtGreaterThanEqual(UUID driverId, String status, Instant since);

    List<TripEntity> findByDeviceIdInAndStartedAtBetweenOrderByStartedAtDesc(
            List<UUID> deviceIds, Instant from, Instant to, Pageable pageable);
}
