package com.trackpro.repository;

import com.trackpro.model.TelemetryEvent;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TelemetryEventRepository extends JpaRepository<TelemetryEvent, UUID> {
  Optional<TelemetryEvent> findByDeviceIdAndIngestKey(UUID deviceId,String ingestKey);
  @Query(value="SELECT t.* FROM telemetry_events t WHERE t.device_id=:device AND t.ingest_key=:key",nativeQuery=true)
  Optional<TelemetryEvent> findRawIngestReceipt(@Param("device") UUID deviceId,@Param("key") String key);
  Optional<TelemetryEvent> findTopByDeviceIdAndEventTimeLessThanOrderByEventTimeDescReceivedAtDescIdDesc(UUID deviceId,Instant eventTime);
  boolean existsByDeviceIdAndEventTimeAfterAndIdNot(UUID deviceId,Instant eventTime,UUID id);
  /** True when a newer valid (not reported invalid) position exists; position-less frames never count. */
  @Query("select count(t)>0 from TelemetryEvent t where t.device.id=:device and t.eventTime>:at and t.id<>:id"
      + " and t.latitude is not null and t.longitude is not null and (t.gpsFix is null or t.gpsFix=true)")
  boolean existsNewerValidPosition(@Param("device") UUID deviceId,@Param("at") Instant eventTime,@Param("id") UUID id);
  @Query("select t.ignition from TelemetryEvent t where t.device.id=:device and t.eventTime<=:at and t.id<>:id and t.ignition is not null"
      + " order by t.eventTime desc,t.receivedAt desc,t.id desc")
  List<Boolean> findPreviousIgnition(@Param("device") UUID deviceId,@Param("at") Instant eventTime,@Param("id") UUID id,Pageable page);
  /** Newest report by device event time; receipt time and id only break ties. */
  Optional<TelemetryEvent> findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(UUID deviceId);
  Page<TelemetryEvent> findByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(UUID deviceId,Pageable pageable);
  @Query("select t from TelemetryEvent t where t.device.id=:device and t.latitude is not null and t.longitude is not null"
      + " and (t.gpsFix is null or t.gpsFix=true) order by t.eventTime desc,t.receivedAt desc,t.id desc")
  List<TelemetryEvent> findValidPositions(@Param("device") UUID deviceId,Pageable page);
  /** Newest position whose fix was not reported invalid; invalid fixes are stored but never move the latest position. */
  default Optional<TelemetryEvent> findLatestValidPosition(UUID deviceId){
    return findValidPositions(deviceId,org.springframework.data.domain.PageRequest.of(0,1)).stream().findFirst();
  }
  @Query(value="""
      SELECT t.* FROM devices d JOIN telemetry_events t ON t.id=(
          SELECT latest.id FROM telemetry_events latest WHERE latest.device_id=d.id AND (d.data_visible_from IS NULL OR latest.event_time>=d.data_visible_from)
          ORDER BY latest.event_time DESC,latest.received_at DESC,latest.id DESC LIMIT 1)
      WHERE d.id IN (:ids)
      """,nativeQuery=true)
  List<TelemetryEvent> findInsightLatestReports(@Param("ids") List<UUID> ids);
  @Query(value="""
      SELECT t.* FROM devices d JOIN telemetry_events t ON t.id=(
          SELECT latest.id FROM telemetry_events latest WHERE latest.device_id=d.id AND (d.data_visible_from IS NULL OR latest.event_time>=d.data_visible_from)
          AND latest.latitude IS NOT NULL AND latest.longitude IS NOT NULL AND (latest.gps_fix IS NULL OR latest.gps_fix=true)
          ORDER BY latest.event_time DESC,latest.received_at DESC,latest.id DESC LIMIT 1)
      WHERE d.id IN (:ids)
      """,nativeQuery=true)
  List<TelemetryEvent> findLatestPositionsBatch(@Param("ids") List<UUID> ids);
  interface TripMileage { UUID getTripId(); Double getDistanceM(); Long getSamples(); }

  @Query(value="""
      WITH samples AS (
        SELECT t.id AS trip_id,e.odometer_m,
          LAG(e.odometer_m) OVER(PARTITION BY t.id ORDER BY e.event_time,e.received_at,e.id) AS previous_m
        FROM trips t JOIN devices visible_device ON visible_device.id=t.device_id JOIN telemetry_events e ON e.device_id=t.device_id
        WHERE t.id IN (:tripIds) AND (visible_device.data_visible_from IS NULL OR t.started_at>=visible_device.data_visible_from) AND e.event_time>=t.started_at
          AND e.event_time<CASE WHEN t.ended_at IS NOT NULL AND t.ended_at<:to THEN t.ended_at ELSE :to END
          AND e.odometer_m IS NOT NULL AND e.odometer_m>=0
      )
      SELECT CAST(trip_id AS VARCHAR(36)) AS "tripId",
        CAST(SUM(CASE WHEN previous_m IS NOT NULL AND odometer_m>=previous_m THEN odometer_m-previous_m ELSE 0 END) AS DOUBLE PRECISION) AS "distanceM",
        COUNT(*) AS "samples" FROM samples GROUP BY trip_id
      """,nativeQuery=true)
  List<TripMileage> aggregateTripMileage(@Param("tripIds") List<UUID> tripIds,@Param("to") Instant to);
  interface MileageAggregate {
    UUID getDeviceId();
    Double getDistanceM();
    Long getSampleCount();
  }

  @Query(value = """
      WITH samples AS (
        SELECT device_id, odometer_m,
          LAG(odometer_m) OVER (PARTITION BY device_id ORDER BY event_time, received_at, id) AS previous_m
        FROM telemetry_events
        WHERE device_id IN (:deviceIds) AND event_time >= :from AND event_time < :to AND EXISTS (SELECT 1 FROM devices visible_device WHERE visible_device.id=device_id AND (visible_device.data_visible_from IS NULL OR event_time>=visible_device.data_visible_from))
          AND odometer_m IS NOT NULL AND odometer_m >= 0
      )
      SELECT CAST(device_id AS VARCHAR(36)) AS "deviceId",
        CAST(SUM(CASE WHEN previous_m IS NOT NULL AND odometer_m >= previous_m
          THEN odometer_m - previous_m ELSE 0 END) AS DOUBLE PRECISION) AS "distanceM",
        COUNT(*) AS "sampleCount"
      FROM samples GROUP BY device_id
      """, nativeQuery = true)
  List<MileageAggregate> aggregateMileage(@Param("deviceIds") List<UUID> deviceIds,
      @Param("from") Instant from, @Param("to") Instant to);

  Optional<TelemetryEvent> findTopByDeviceIdAndEventTimeGreaterThanEqualOrderByEventTimeAsc(
      UUID deviceId, Instant time);

  Optional<TelemetryEvent> findTopByDeviceIdAndEventTimeBeforeOrderByEventTimeDesc(
      UUID deviceId, Instant time);

  @Query(
      "select t from TelemetryEvent t where t.device.id = :deviceId and t.eventTime >= :from and"
          + " t.eventTime < :to order by t.eventTime asc, t.receivedAt asc")
  List<TelemetryEvent> findReportSamples(
      UUID deviceId, Instant from, Instant to, Pageable pageable);

  Optional<TelemetryEvent> findTopByDeviceIdOrderByEventTimeDesc(UUID deviceId);

  Page<TelemetryEvent> findByDeviceIdOrderByEventTimeDesc(UUID deviceId, Pageable pageable);

  Optional<TelemetryEvent> findTopByDeviceIdOrderByReceivedAtDesc(UUID deviceId);

  Page<TelemetryEvent> findByDeviceIdOrderByReceivedAtDesc(UUID deviceId, Pageable pageable);

  Page<TelemetryEvent> findByDeviceIdAndEventTimeGreaterThanEqualAndEventTimeLessThanOrderByEventTimeDesc(
      UUID deviceId,Instant from,Instant to,Pageable pageable);

  Optional<TelemetryEvent>
      findTopByDeviceIdAndLatitudeIsNotNullAndLongitudeIsNotNullOrderByReceivedAtDesc(
          UUID deviceId);

  Optional<TelemetryEvent> findTopByDeviceIdAndVoltageMvIsNotNullOrderByReceivedAtDesc(
      UUID deviceId);

  Optional<TelemetryEvent> findTopByDeviceIdAndVoltageMvBetweenOrderByReceivedAtDesc(
      UUID deviceId, Integer minimumMv, Integer maximumMv);

  Optional<TelemetryEvent> findTopByDeviceIdAndRawPayloadContainingIgnoreCaseOrderByReceivedAtDesc(
      UUID deviceId, String rawPayload);

  @Query("select t from TelemetryEvent t where t.device.id in :deviceIds order by t.eventTime desc, t.receivedAt desc, t.id desc")
  List<TelemetryEvent> findRecentForDevices(
      @Param("deviceIds") List<UUID> deviceIds, Pageable pageable);

  @Query(
      "select t from TelemetryEvent t where t.device.id = :deviceId and t.eventTime between :from"
          + " and :to order by t.eventTime desc")
  List<TelemetryEvent> findHistory(
      @Param("deviceId") UUID deviceId, @Param("from") Instant from, @Param("to") Instant to);

  @Query(
      "select t from TelemetryEvent t where t.device.id = :deviceId and t.eventTime between :from"
          + " and :to and t.latitude is not null and t.longitude is not null order by t.eventTime"
          + " asc, t.id asc")
  List<TelemetryEvent> findPlayback(
      @Param("deviceId") UUID deviceId,
      @Param("from") Instant from,
      @Param("to") Instant to,
      Pageable pageable);

  /** Replay columns only (no entity state): a day of 5-second reporting is ~17,000 rows. */
  @Query(
      "select new com.trackpro.repository.PlaybackSample(t.id, t.eventTime, t.receivedAt,"
          + " t.latitude, t.longitude, t.speedKph, t.headingDeg, t.ignition, t.voltageMv) from TelemetryEvent t"
          + " where t.device.id = :deviceId and t.eventTime between :from and :to and t.latitude is not null"
          + " and t.longitude is not null order by t.eventTime asc, t.id asc")
  List<PlaybackSample> findPlaybackSamples(
      @Param("deviceId") UUID deviceId,
      @Param("from") Instant from,
      @Param("to") Instant to,
      Pageable pageable);

  // One indexed seek per tracker avoids evaluating a correlated MAX for every historical row.
  @org.springframework.data.jpa.repository.QueryHints(
      @jakarta.persistence.QueryHint(name = "jakarta.persistence.query.timeout", value = "5000"))
  Optional<TelemetryEvent> findTopByDeviceIdOrderByReceivedAtDescIdDesc(UUID deviceId);

  @org.springframework.data.jpa.repository.QueryHints(
      @jakarta.persistence.QueryHint(name = "jakarta.persistence.query.timeout", value = "5000"))
  Optional<TelemetryEvent>
      findTopByDeviceIdAndLatitudeIsNotNullAndLongitudeIsNotNullOrderByReceivedAtDescIdDesc(
          UUID deviceId);

  default List<TelemetryEvent> findLatestForDevices(List<UUID> deviceIds) {
    return latestBatches(deviceIds,true);
  }

  default List<TelemetryEvent> findLatestReportsForDevices(List<UUID> deviceIds) {
    return latestBatches(deviceIds,false);
  }
  private List<TelemetryEvent> latestBatches(List<UUID> deviceIds,boolean position){
    if(deviceIds.size()>1000)throw new com.trackpro.exception.BadRequestException("Select at most 1000 vehicles");
    var ids=deviceIds.stream().distinct().toList();var found=new java.util.HashMap<UUID,TelemetryEvent>();
    for(int offset=0;offset<ids.size();offset+=200){var batch=ids.subList(offset,Math.min(offset+200,ids.size()));
        for(var event:position?findLatestPositionsBatch(batch):findInsightLatestReports(batch))found.put(event.getDevice().getId(),event);}
    return ids.stream().filter(found::containsKey).map(found::get).toList();
  }
}
