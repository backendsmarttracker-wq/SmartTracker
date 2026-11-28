package com.trackpro.repository;

import com.trackpro.model.DeviceAlert;
import java.util.Collection;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeviceAlertRepository extends JpaRepository<DeviceAlert, UUID> {
    boolean existsByFuelEventId(UUID fuelEventId);

    Page<DeviceAlert> findByDeviceIdOrderByAlertTimeDesc(UUID deviceId, Pageable pageable);
    List<DeviceAlert> findByDeviceIdInOrderByAlertTimeDesc(List<UUID> deviceIds,Pageable pageable);

    List<DeviceAlert> findByDeviceIdAndAcknowledgedFalseOrderByAlertTimeDesc(UUID deviceId);
    List<DeviceAlert> findByDeviceIdAndAcknowledgedFalseOrderByAlertTimeDesc(UUID deviceId, Pageable pageable);
    List<DeviceAlert> findByDeviceIdInAndAcknowledgedFalseOrderByAlertTimeDesc(List<UUID> deviceIds,Pageable pageable);

    @Query("SELECT DISTINCT a FROM DeviceAlert a LEFT JOIN a.device.assignedUsers au WHERE a.device.owner.id = :userId OR au.id = :userId ORDER BY a.alertTime DESC")
    List<DeviceAlert> findByDeviceOwnerIdOrderByAlertTimeDesc(@Param("userId") UUID userId, Pageable pageable);

    @Query("SELECT DISTINCT a FROM DeviceAlert a LEFT JOIN a.device.assignedUsers au WHERE a.device.owner.id = :userId OR au.id = :userId OR a.device.organisation.id = :orgId ORDER BY a.alertTime DESC")
    List<DeviceAlert> findByDeviceOwnerOrOrgOrderByAlertTimeDesc(@Param("userId") UUID userId, @Param("orgId") UUID orgId, Pageable pageable);

    long countByAcknowledgedFalse();

    Page<DeviceAlert> findAllByOrderByAlertTimeDesc(Pageable pageable);

    @Modifying
    @Query("update DeviceAlert a set a.acknowledged = true, a.ackAt = :now, a.ackBy = :user where a.id = :id")
    int acknowledge(@Param("id") UUID id, @Param("user") com.trackpro.model.UserEntity user, @Param("now") Instant now);

    List<DeviceAlert> findTop2ByDeviceIdAndAlertTypeAndAcknowledgedFalseOrderByAlertTimeDesc(UUID deviceId, com.trackpro.alert.AlertType alertType);

    boolean existsByDeviceIdAndAlertTypeIn(UUID deviceId, Collection<com.trackpro.alert.AlertType> alertTypes);
    java.util.Optional<DeviceAlert> findFirstByDeviceIdAndAlertTypeInOrderByAlertTimeDesc(UUID deviceId, Collection<com.trackpro.alert.AlertType> alertTypes);

    @Query("SELECT DISTINCT a FROM DeviceAlert a LEFT JOIN a.device.assignedUsers au WHERE (a.device.owner.id = :userId OR au.id = :userId OR a.device.organisation.id = :orgId) "
            + "AND a.alertTime BETWEEN :from AND :to ORDER BY a.alertTime DESC")
    List<DeviceAlert> findForFleetBetween(@Param("userId") UUID userId, @Param("orgId") UUID orgId,
                                          @Param("from") Instant from, @Param("to") Instant to, Pageable pageable);

    /** Alerts raised while a vehicle drove a replayed period, with the geofence name, in time order. */
    @Query("select new com.trackpro.history.RouteEvent(a.id,a.alertTime,a.alertType,a.severity,a.message,a.latitude,a.longitude,a.speedKph,g.name)"
            + " from DeviceAlert a left join a.relatedGeofence g where a.device.id=:deviceId and a.alertTime between :from and :to"
            + " order by a.alertTime asc, a.id asc")
    List<com.trackpro.history.RouteEvent> findRouteEvents(@Param("deviceId") UUID deviceId, @Param("from") Instant from,
            @Param("to") Instant to, Pageable pageable);
}
