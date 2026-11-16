package com.trackpro.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.TelemetryEvent;
import com.trackpro.repository.DeviceAlertRepository;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.FuelReadingRepository;
import com.trackpro.repository.MaintenanceRepository;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.repository.TripRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

@Service
@org.springframework.transaction.annotation.Transactional(readOnly=true)
public class FleetToolRegistry {
    private final DeviceRepository devices;
    private final TelemetryEventRepository telemetry;
    private final DeviceAlertRepository alerts;
    private final TripRepository trips;
    private final FuelReadingRepository fuel;
    private final MaintenanceRepository maintenance;
    private final UserRepository users;
    private final ObjectMapper mapper;
    private final FleetAiCapabilityCatalog capabilities;
    private final com.trackpro.service.FleetReadScope readScope;
    private final com.trackpro.service.MaintenanceWorkspaceService workOrders;

    public FleetToolRegistry(DeviceRepository devices, TelemetryEventRepository telemetry,
            DeviceAlertRepository alerts, TripRepository trips, FuelReadingRepository fuel,
            MaintenanceRepository maintenance, UserRepository users, ObjectMapper mapper,
            FleetAiCapabilityCatalog capabilities,com.trackpro.service.FleetReadScope readScope,com.trackpro.service.MaintenanceWorkspaceService workOrders) {
        this.devices = devices;
        this.telemetry = telemetry;
        this.alerts = alerts;
        this.trips = trips;
        this.fuel = fuel;
        this.maintenance = maintenance;
        this.users = users;
        this.mapper = mapper;
        this.capabilities = capabilities;this.readScope=readScope;this.workOrders=workOrders;
    }

    public FleetScope currentScope() {
        var user = users.findById(CurrentUser.userId()).orElseThrow();
        UUID orgId = user.getOrganisation() == null ? null : user.getOrganisation().getId();
        var selected=AiTenantScope.current();
        List<DeviceEntity> fleet=readScope.devices(selected,"ai","vehicles");
        return new FleetScope(user.getId(), orgId, user.getDisplayName(), fleet,selected,readScope.entitlementKey(fleet));
    }

    public ToolResult route(String question, FleetScope scope) {
        String query = question.toLowerCase(Locale.ROOT);
        DeviceEntity device = matchDevice(query, scope.fleet());
        if (device != null && containsAny(query, "where", "location", "status", "speed", "battery", "ignition")) {
            return new ToolResult("get_vehicle_summary", vehicleSummary(device));
        }
        if (containsAny(query, "alert", "warning", "risk", "urgent")) return activeAlerts(scope);
        if (containsAny(query, "trip", "journey")) return recentTrips(scope);
        if (containsAny(query, "fuel", "pilferage", "refuelling")) return fuelSummary(scope, device);
        if (containsAny(query, "maintenance", "service", "due")) return maintenanceStatus(scope);
        if (containsAny(query, "idle", "moving", "running", "fleet", "vehicle", "today", "summary", "health")) {
            return fleetSummary(scope);
        }
        return fleetSummary(scope);
    }

    public ToolResult execute(String intent, Map<String, String> entities, FleetScope scope) {
        capabilities.requireAccess(toolName(intent));
        DeviceEntity device = resolveDevice(entities.get("vehicle"), scope.fleet());
        return switch (intent) {
            case "vehicle_location", "vehicle_status" -> device == null
                    ? new ToolResult("get_vehicle_summary", json(Map.of("error", "vehicle_required")))
                    : new ToolResult("get_vehicle_summary", vehicleSummary(device));
            case "moving_vehicles", "stopped_vehicles", "idle_vehicles", "offline_vehicles", "online_vehicles",
                    "fleet_status", "fleet_summary", "daily_summary", "weekly_summary" -> fleetSummary(scope);
            case "trip_history", "recent_trips", "distance_travelled" -> recentTrips(scope);
            case "fuel_consumption", "fuel_level", "fuel_anomaly", "fuel_drop", "fuel_refill" -> fuelSummary(scope, device);
            case "maintenance_status", "maintenance_due" -> maintenanceStatus(scope);
            case "driver_behavior", "driver_score", "speeding_events", "harsh_braking", "harsh_acceleration",
                    "geofence_status", "geofence_entry", "geofence_exit", "geofence_violations",
                    "active_alerts", "vehicle_alerts" -> activeAlerts(scope);
            default -> fleetSummary(scope);
        };
    }

    private String toolName(String intent) {
        return switch (intent) {
            case "vehicle_location" -> "get_vehicle_location";
            case "vehicle_status" -> "get_vehicle_status";
            case "moving_vehicles" -> "get_moving_vehicles";
            case "idle_vehicles" -> "get_idle_vehicles";
            case "stopped_vehicles" -> "get_stopped_vehicles";
            case "offline_vehicles" -> "get_offline_vehicles";
            case "online_vehicles" -> "get_online_vehicles";
            case "trip_history" -> "get_trip_history";
            case "recent_trips" -> "get_recent_trips";
            case "distance_travelled" -> "get_trip_distance";
            case "fuel_level" -> "get_fuel_level";
            case "fuel_consumption" -> "get_fuel_consumption";
            case "fuel_refill" -> "get_fuel_refills";
            case "fuel_drop" -> "get_fuel_drops";
            case "fuel_anomaly" -> "get_fuel_anomalies";
            case "maintenance_due" -> "get_upcoming_service";
            case "maintenance_status" -> "get_maintenance_status";
            case "speeding_events" -> "get_speeding_events";
            case "harsh_braking" -> "get_harsh_braking_events";
            case "harsh_acceleration" -> "get_harsh_acceleration_events";
            case "driver_score" -> "get_driver_score";
            case "driver_behavior" -> "get_driver_behavior";
            case "active_alerts", "vehicle_alerts", "geofence_status", "geofence_entry", "geofence_exit", "geofence_violations" -> "get_active_alerts";
            default -> "get_fleet_status";
        };
    }

    private ToolResult fleetSummary(FleetScope scope) {
        capabilities.requireAccess("get_fleet_status");
        List<Map<String, Object>> rows = new ArrayList<>();
        int moving = 0, idle = 0, offline = 0;
        Instant staleAt = Instant.now().minus(Duration.ofMinutes(15));
        var latestByDevice=new java.util.HashMap<UUID,TelemetryEvent>();
        if(!scope.fleet().isEmpty())telemetry.findLatestReportsForDevices(scope.fleet().stream().map(DeviceEntity::getId).toList()).forEach(event->latestByDevice.put(event.getDevice().getId(),event));
        for (DeviceEntity device : scope.fleet()) {
            TelemetryEvent latest = latestByDevice.get(device.getId());
            boolean stale = latest == null || latest.getReceivedAt().isBefore(staleAt);
            double speed = latest == null || latest.getSpeedKph() == null ? 0 : latest.getSpeedKph();
            String state = stale ? "offline" : speed >= 3 ? "moving" : Boolean.TRUE.equals(latest.getIgnition()) ? "idling" : "stopped";
            if ("moving".equals(state)) moving++; else if ("idling".equals(state)) idle++; else if ("offline".equals(state)) offline++;
            rows.add(Map.of("vehicleId", device.getId(), "vehicleName", device.getName(), "status", state,
                    "speedKph", speed, "lastUpdated", latest == null ? "never" : latest.getReceivedAt().toString()));
        }
        return new ToolResult("get_fleet_summary", json(Map.of("total", scope.fleet().size(), "moving", moving,
                "idling", idle, "offline", offline, "vehicles", rows)));
    }

    private ToolResult activeAlerts(FleetScope scope) {
        capabilities.requireAccess("get_active_alerts");
        var ids=scope.fleet().stream().map(DeviceEntity::getId).toList();
        var rows = (ids.isEmpty()?List.<com.trackpro.model.DeviceAlert>of():alerts.findByDeviceIdInAndAcknowledgedFalseOrderByAlertTimeDesc(ids,PageRequest.of(0,15))).stream()
                .filter(alert -> !alert.isAcknowledged())
                .map(alert -> Map.of("vehicleName", alert.getDevice().getName(), "type", alert.getAlertType().name(),
                        "severity", alert.getSeverity().name(), "time", alert.getAlertTime(),
                        "message", alert.getMessage() == null ? "" : alert.getMessage())).toList();
        return new ToolResult("get_active_alerts", json(Map.of("count", rows.size(), "alerts", rows)));
    }

    private ToolResult recentTrips(FleetScope scope) {
        capabilities.requireAccess("get_recent_trips");
        Instant to = Instant.now();
        List<UUID> ids = scope.fleet().stream().map(DeviceEntity::getId).toList();
        var rows = ids.isEmpty() ? List.of() : trips.findByDeviceIdInAndStartedAtBetweenOrderByStartedAtDesc(
                ids, to.minus(Duration.ofDays(7)), to, PageRequest.of(0, 15)).stream()
                .map(trip -> Map.of("vehicleName", trip.getDevice().getName(), "status", trip.getStatus(),
                        "startedAt", trip.getStartedAt(), "endedAt", trip.getEndedAt() == null ? "in progress" : trip.getEndedAt().toString()))
                .toList();
        return new ToolResult("get_recent_trips", json(Map.of("periodDays", 7, "trips", rows)));
    }

    private ToolResult fuelSummary(FleetScope scope, DeviceEntity selected) {
        capabilities.requireAccess("get_fuel_level");
        List<DeviceEntity> selectedFleet = selected == null ? scope.fleet().stream().limit(10).toList() : List.of(selected);
        var vehicleIds=selectedFleet.stream().map(DeviceEntity::getId).collect(java.util.stream.Collectors.toSet());
        var sensors=readScope.devices(scope.organisationIds(),"fuel","sensors").stream().filter(sensor->sensor.getGatewayDevice()!=null&&vehicleIds.contains(sensor.getGatewayDevice().getId())).toList();
        var readings=new java.util.HashMap<UUID,com.trackpro.model.FuelReading>();
        if(!sensors.isEmpty())fuel.latestSensors(sensors.stream().map(DeviceEntity::getId).toList()).forEach(reading->readings.put(reading.getDevice().getId(),reading));
        var rows=selectedFleet.stream().map(device->{
            var attached=sensors.stream().filter(sensor->sensor.getGatewayDevice().getId().equals(device.getId())).toList();
            var values=attached.stream().map(sensor->readings.get(sensor.getId())).filter(java.util.Objects::nonNull).toList();
            boolean complete=!attached.isEmpty()&&values.size()==attached.size();
            Double liters=complete&&values.stream().allMatch(reading->reading.getFuelLiters()!=null&&Double.isFinite(reading.getFuelLiters())&&reading.getFuelLiters()>=0)?values.stream().mapToDouble(com.trackpro.model.FuelReading::getFuelLiters).sum():null;
            double capacity=attached.stream().mapToDouble(sensor->sensor.getTankCapacityLiters()==null?0:sensor.getTankCapacityLiters()).sum();
            Double percent=null;
            if(liters!=null&&capacity>0&&attached.stream().allMatch(sensor->sensor.getTankCapacityLiters()!=null&&sensor.getTankCapacityLiters()>0))percent=Math.min(100,liters/capacity*100);
            else if(complete&&values.size()==1)percent=values.get(0).getFuelLevelPct();
            var updated=values.stream().map(com.trackpro.model.FuelReading::getEventTime).filter(java.util.Objects::nonNull).min(Instant::compareTo).orElse(null);
            Map<String,Object> row=new LinkedHashMap<>();row.put("vehicleName",device.getName());row.put("fuelLevelPct",percent);row.put("fuelLiters",liters);row.put("lastUpdated",updated);row.put("sensorCount",attached.size());row.put("status",!complete?"INCOMPLETE":updated==null||updated.isBefore(Instant.now().minusSeconds(900))?"STALE":"REPORTED");return row;
        }).toList();
        return new ToolResult("get_fuel_consumption", json(Map.of("latestReadings", rows,"maximumVehicles",10)));
    }

    private ToolResult maintenanceStatus(FleetScope scope) {
        capabilities.requireAccess("get_maintenance_status");
        var page=workOrders.list(PageRequest.of(0,15),"",scope.organisationIds(),"");
        var rows=page.getContent().stream().map(record->{Map<String,Object> row=new LinkedHashMap<>();row.put("vehicle",record.vehiclePlate());row.put("task",record.task());row.put("status",record.status());row.put("dueDate",record.dueDate());return row;}).toList();
        return new ToolResult("get_maintenance_status", json(Map.of("asOf", LocalDate.now(java.time.ZoneOffset.UTC), "records", rows,"totalRecords",page.getTotalElements())));
    }

    private String vehicleSummary(DeviceEntity device) {
        capabilities.requireAccess("get_vehicle_status");
        TelemetryEvent latest = telemetry.findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(device.getId()).orElse(null);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("vehicleId", device.getId());
        result.put("vehicleName", device.getName());
        result.put("plate", device.getVehiclePlate());
        result.put("configuredStatus", device.getStatus());
        if (latest != null) {
            result.put("latitude", latest.getLatitude());
            result.put("longitude", latest.getLongitude());
            result.put("speedKph", latest.getSpeedKph());
            result.put("ignition", latest.getIgnition());
            result.put("batteryVoltage", latest.getVoltageMv() == null ? null : latest.getVoltageMv() / 1000d);
            result.put("lastUpdated", latest.getReceivedAt());
        } else result.put("telemetry", "unavailable");
        return json(result);
    }

    private DeviceEntity matchDevice(String query, List<DeviceEntity> fleet) {
        return fleet.stream().filter(device -> query.contains(device.getName().toLowerCase(Locale.ROOT))
                || device.getVehiclePlate() != null && query.contains(device.getVehiclePlate().toLowerCase(Locale.ROOT)))
                .findFirst().orElse(null);
    }

    private DeviceEntity resolveDevice(String value, List<DeviceEntity> fleet) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.toLowerCase(Locale.ROOT);
        return fleet.stream().filter(device -> device.getName().equalsIgnoreCase(value)
                || device.getVehiclePlate() != null && device.getVehiclePlate().equalsIgnoreCase(value)
                || device.getId().toString().equals(normalized)).findFirst().orElse(null);
    }

    private boolean containsAny(String value, String... needles) {
        for (String needle : needles) if (value.contains(needle)) return true;
        return false;
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Unable to serialize fleet tool result", error); }
    }

    public record FleetScope(UUID userId, UUID orgId, String displayName, List<DeviceEntity> fleet,List<UUID> organisationIds,String entitlementKey) {
        public FleetScope(UUID userId,UUID orgId,String displayName,List<DeviceEntity> fleet){this(userId,orgId,displayName,fleet,null,"");}
        public FleetScope(UUID userId,UUID orgId,String displayName,List<DeviceEntity> fleet,List<UUID> organisationIds){this(userId,orgId,displayName,fleet,organisationIds,"");}
        public String identity(){return userId+":"+com.trackpro.security.TokenHasher.sha256Hex(String.valueOf(organisationIds)+":"+fleet.stream().map(device->device.getId().toString()).sorted().toList()+":"+entitlementKey);}
    }
    public record ToolResult(String tool, String json) {}
}
