package com.trackpro.service;

import com.trackpro.dto.device.DeviceDto;
import com.trackpro.licensing.DeviceLicenceGate;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Fuel Hub overview: fleet fuel figures from the latest reading of every licensed fuel sensor in scope, plus
 * consumption, refuels, trip distance and fuel alerts in a period (default: last 30 days).
 * Consumption sums ordinary drops between consecutive readings; a single drop above the drain step is treated as
 * a drain, a rise above the refuel step as a refuel. Tank bands use every sensor with a known percentage.
 */
@Service
public class FuelOverviewService {
    static final double LOW_PCT = 15, WARN_PCT = 30, DRAIN_STEP_L = 8, REFUEL_STEP_L = 5;
    static final int CRITICAL_ROWS = 7, EVENT_ROWS = 7, MAX_SENSORS = 500;

    public record Summary(int vehiclesReporting, Double avgFuelPct, Double fuelInTanksL, Double fleetKmPerL,
                          double consumedL, double distanceKm, double refuelledL, int refuelCount, int lowFuelVehicles, int sensors) {}
    public record Band(String key, String label, int count) {}
    public record TankRow(UUID sensorId, String vehicle, Double litres, Double pct, Double capacity) {}
    public record EventRow(UUID id, String type, String vehicle, String message, Instant time) {}
    public record Overview(Instant from, Instant to, Summary summary, List<Band> bands, int noCapacity,
                           List<TankRow> critical, int criticalTotal, Map<String, Integer> eventsByType, List<EventRow> latestEvents) {}

    private final DeviceDirectoryService directory;
    private final DeviceLicenceGate licences;
    private final NamedParameterJdbcTemplate jdbc;

    public FuelOverviewService(DeviceDirectoryService directory, DeviceLicenceGate licences, NamedParameterJdbcTemplate jdbc) {
        this.directory = directory;
        this.licences = licences;
        this.jdbc = jdbc;
    }

    public Overview overview(Instant from, Instant to, List<UUID> selected) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(Duration.ofDays(30)) : from;
        if (!start.isBefore(end)) throw new com.trackpro.exception.BadRequestException("The period must start before it ends");
        if (Duration.between(start, end).toDays() > 366) throw new com.trackpro.exception.BadRequestException("Choose a period of at most one year");

        // The directory serves at most 200 rows per page; read every page up to the overview's sensor budget.
        List<DeviceDto> sensors = new java.util.ArrayList<>();
        for (int page = 0; sensors.size() < MAX_SENSORS; page++) {
            var batch = directory.page(PageRequest.of(page, 200), "", selected, "sensors");
            sensors.addAll(batch.getContent());
            if (!batch.hasNext()) break;
        }
        List<UUID> ids = sensors.stream().map(DeviceDto::id).toList();
        var allowed = ids.isEmpty() ? java.util.Set.<UUID>of() : licences.permitted(ids, "fuel");
        Map<UUID, DeviceDto> byId = new HashMap<>();
        sensors.stream().filter(s -> allowed.contains(s.id())).forEach(s -> byId.put(s.id(), s));
        if (byId.isEmpty()) return empty(start, end);
        Map<String, Object> params = new HashMap<>(Map.of("ids", byId.keySet(), "from", Timestamp.from(start), "to", Timestamp.from(end)));

        // Latest reading per sensor.
        List<TankRow> tanks = new ArrayList<>();
        jdbc.query("""
            SELECT device_id, fuel_liters, fuel_level_pct FROM (
                SELECT f.device_id, f.fuel_liters, f.fuel_level_pct,
                       ROW_NUMBER() OVER (PARTITION BY f.device_id ORDER BY f.event_time DESC, f.received_at DESC) AS newest
                  FROM fuel_readings f WHERE f.device_id IN (:ids)) ranked
             WHERE newest = 1
            """, params, row -> {
            UUID id = row.getObject("device_id", UUID.class);
            DeviceDto sensor = byId.get(id);
            Double capacity = sensor.tankCapacityLiters() != null && sensor.tankCapacityLiters() > 0 ? sensor.tankCapacityLiters() : null;
            Double litres = (Double) row.getObject("fuel_liters");
            Double pct = (Double) row.getObject("fuel_level_pct");
            if (litres == null && pct != null && capacity != null) litres = pct * capacity / 100;
            if (pct == null && litres != null && capacity != null) pct = Math.min(100, Math.max(0, litres / capacity * 100));
            String vehicle = sensor.gatewayDeviceName() != null ? sensor.gatewayDeviceName()
                    : sensor.vehiclePlate() != null ? sensor.vehiclePlate() : sensor.name();
            tanks.add(new TankRow(id, vehicle, litres, pct, capacity));
        });

        // Consumption and refuels from consecutive readings in the period (per sensor, in time order).
        double[] flows = new double[3];
        Map<UUID, Double> previous = new HashMap<>();
        jdbc.query("""
            SELECT device_id, fuel_liters FROM fuel_readings
             WHERE device_id IN (:ids) AND event_time >= :from AND event_time < :to AND fuel_liters IS NOT NULL
             ORDER BY device_id, event_time, received_at
             LIMIT 200000
            """, params, row -> {
            UUID id = row.getObject("device_id", UUID.class);
            double litres = row.getDouble("fuel_liters");
            Double before = previous.put(id, litres);
            if (before == null) return;
            double drop = before - litres;
            if (drop > 0 && drop <= DRAIN_STEP_L) flows[0] += drop;          // ordinary consumption
            else if (-drop > REFUEL_STEP_L) { flows[1] += -drop; flows[2]++; } // refuel
        });

        // Distance of the vehicles carrying these sensors (their gateway trackers) in the period.
        List<UUID> vehicles = sensors.stream().filter(s -> byId.containsKey(s.id())).map(DeviceDto::gatewayDeviceId)
                .filter(java.util.Objects::nonNull).distinct().toList();
        double distanceKm = 0;
        if (!vehicles.isEmpty()) {
            Map<String, Object> tripParams = new HashMap<>(params);
            tripParams.put("vehicles", vehicles);
            Double metres = jdbc.queryForObject("""
                SELECT COALESCE(SUM(route_distance_m), 0) FROM trips
                 WHERE device_id IN (:vehicles) AND started_at >= :from AND started_at < :to
                """, tripParams, Double.class);
            distanceKm = metres == null ? 0 : metres / 1000;
        }

        // Fuel alerts (low fuel, drainage) for the sensors and their vehicles.
        Map<String, Object> alertParams = new HashMap<>(params);
        List<UUID> alertDevices = new ArrayList<>(byId.keySet());
        alertDevices.addAll(vehicles);
        alertParams.put("devices", alertDevices);
        Map<String, Integer> byType = new LinkedHashMap<>();
        jdbc.query("""
            SELECT alert_type, COUNT(*) AS n FROM device_alerts
             WHERE device_id IN (:devices) AND alert_type IN ('LOW_FUEL','FUEL_DRAINAGE') AND alert_time >= :from AND alert_time < :to
             GROUP BY alert_type ORDER BY alert_type
            """, alertParams, row -> { byType.put(row.getString("alert_type"), row.getInt("n")); });
        List<EventRow> latest = jdbc.query("""
            SELECT a.id, a.alert_type, a.message, a.alert_time, COALESCE(NULLIF(d.vehicle_plate,''), d.name) AS vehicle
              FROM device_alerts a JOIN devices d ON d.id = a.device_id
             WHERE a.device_id IN (:devices) AND a.alert_type IN ('LOW_FUEL','FUEL_DRAINAGE') AND a.alert_time >= :from AND a.alert_time < :to
             ORDER BY a.alert_time DESC LIMIT 7
            """, alertParams, (row, index) -> new EventRow(row.getObject("id", UUID.class), row.getString("alert_type"),
                row.getString("vehicle"), row.getString("message"), row.getTimestamp("alert_time").toInstant()));

        List<TankRow> withPct = tanks.stream().filter(t -> t.pct() != null).toList();
        Double avgPct = withPct.isEmpty() ? null : round(withPct.stream().mapToDouble(TankRow::pct).average().orElse(0), 1);
        Double litresTotal = tanks.stream().anyMatch(t -> t.litres() != null)
                ? round(tanks.stream().filter(t -> t.litres() != null).mapToDouble(TankRow::litres).sum(), 0) : null;
        Double kmPerL = flows[0] > 0 && distanceKm > 0 ? round(distanceKm / flows[0], 2) : null;
        int low = (int) withPct.stream().filter(t -> t.pct() < LOW_PCT).count();
        List<Band> bands = List.of(
                band("critical", "Under 15%", withPct, 0, LOW_PCT),
                band("low", "15 to 30%", withPct, LOW_PCT, WARN_PCT),
                band("mid", "30 to 50%", withPct, WARN_PCT, 50),
                band("good", "50 to 75%", withPct, 50, 75),
                band("full", "75 to 100%", withPct, 75, 100.0001));
        List<TankRow> critical = withPct.stream().filter(t -> t.pct() < WARN_PCT).sorted(Comparator.comparing(TankRow::pct)).toList();
        return new Overview(start, end,
                new Summary(tanks.size(), avgPct, litresTotal, kmPerL, round(flows[0], 1), round(distanceKm, 1),
                        round(flows[1], 1), (int) flows[2], low, byId.size()),
                bands, tanks.size() - withPct.size(), critical.stream().limit(CRITICAL_ROWS).toList(), critical.size(), byType, latest);
    }

    private static Band band(String key, String label, List<TankRow> rows, double from, double to) {
        return new Band(key, label, (int) rows.stream().filter(t -> t.pct() >= from && t.pct() < to).count());
    }

    private static Double round(double value, int places) {
        double scale = Math.pow(10, places);
        return Math.round(value * scale) / scale;
    }

    private static Overview empty(Instant from, Instant to) {
        return new Overview(from, to, new Summary(0, null, null, null, 0, 0, 0, 0, 0, 0),
                List.of(new Band("critical", "Under 15%", 0), new Band("low", "15 to 30%", 0), new Band("mid", "30 to 50%", 0),
                        new Band("good", "50 to 75%", 0), new Band("full", "75 to 100%", 0)),
                0, List.of(), 0, Map.of(), List.of());
    }
}
