package com.trackpro.repository;

import com.trackpro.model.FuelReading;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FuelReadingRepository extends JpaRepository<FuelReading, UUID> {
    /** Raw receipt lookup for idempotent redelivery; deliberately ignores the account-visibility restriction. */
    @Query(value="SELECT f.* FROM fuel_readings f WHERE f.device_id=:device AND f.ingest_key=:key",nativeQuery=true)
    Optional<FuelReading> findRawIngestReceipt(@Param("device") UUID deviceId,@Param("key") String key);
    @Query(value="SELECT f.* FROM devices d JOIN fuel_readings f ON f.id=(SELECT latest.id FROM fuel_readings latest WHERE latest.device_id=d.id AND (d.data_visible_from IS NULL OR latest.event_time>=d.data_visible_from) ORDER BY latest.event_time DESC,latest.received_at DESC,latest.id DESC LIMIT 1) WHERE d.id IN (:ids)",nativeQuery=true)
    List<FuelReading> latestSensors(@Param("ids") List<UUID> ids);

    Optional<FuelReading> findTopByDeviceIdOrderByEventTimeDesc(UUID deviceId);

    Optional<FuelReading> findTopByDeviceGatewayDeviceIdOrderByEventTimeDesc(UUID gatewayDeviceId);

    @Query("select f from FuelReading f where f.device.gatewayDevice.id in :gatewayIds " +
            "and f.eventTime = (select max(f2.eventTime) from FuelReading f2 " +
            "where f2.device.gatewayDevice.id = f.device.gatewayDevice.id)")
    List<FuelReading> findLatestForGatewayDevices(@Param("gatewayIds") List<UUID> gatewayIds);

    @Query("select f from FuelReading f where f.device.id = :deviceId and f.eventTime between :from and :to order by f.eventTime desc,f.id desc")
    List<FuelReading> findHistory(@Param("deviceId") UUID deviceId,
                                  @Param("from") Instant from,
                                  @Param("to") Instant to,org.springframework.data.domain.Pageable page);

    @Query("select f from FuelReading f where f.device.gatewayDevice.id = :gatewayDeviceId and f.eventTime between :from and :to order by f.eventTime desc,f.id desc")
    List<FuelReading> findHistoryByGatewayDeviceId(@Param("gatewayDeviceId") UUID gatewayDeviceId,
                                                   @Param("from") Instant from,
                                                   @Param("to") Instant to,org.springframework.data.domain.Pageable page);
}
