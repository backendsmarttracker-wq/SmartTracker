package com.trackpro.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class FleetResponseFormatter {
    private final ObjectMapper mapper;

    public FleetResponseFormatter(ObjectMapper mapper) { this.mapper = mapper; }

    public String format(String intent, FleetToolRegistry.ToolResult result, Map<String, String> entities) {
        try {
            JsonNode data = mapper.readTree(result.json());
            if ("vehicle_required".equals(data.path("error").asText())) {
                return "Please include the vehicle name or registration number so I can check the correct asset.";
            }
            return switch (intent) {
                case "vehicle_location", "vehicle_status" -> vehicle(data);
                case "moving_vehicles", "stopped_vehicles", "idle_vehicles", "offline_vehicles", "online_vehicles" -> vehiclesByState(intent, data);
                case "fleet_status", "fleet_summary", "daily_summary", "weekly_summary" -> fleet(data, entities.get("dateRange"));
                case "trip_history", "recent_trips", "distance_travelled" -> trips(data, intent);
                case "fuel_consumption", "fuel_level", "fuel_anomaly", "fuel_drop", "fuel_refill" -> fuel(data);
                case "maintenance_status", "maintenance_due" -> maintenance(data, intent);
                default -> alerts(data, intent);
            };
        } catch (Exception error) {
            throw new IllegalStateException("Unable to format fleet response", error);
        }
    }

    private String vehicle(JsonNode data) {
        String name = data.path("vehicleName").asText("Vehicle");
        if (data.has("telemetry")) return name + " has no telemetry available yet.";
        double speed = data.path("speedKph").asDouble(0);
        String state = speed >= 3 ? "moving" : data.path("ignition").asBoolean(false) ? "idling" : "stopped";
        String coordinates = data.path("latitude").isNumber() && data.path("longitude").isNumber()
                ? String.format(Locale.ROOT, " at %.6f, %.6f", data.path("latitude").asDouble(), data.path("longitude").asDouble())
                : " (location unavailable)";
        String battery = data.path("batteryVoltage").isNumber()
                ? String.format(Locale.ROOT, " Battery: %.2f V.", data.path("batteryVoltage").asDouble()) : "";
        return String.format(Locale.ROOT, "%s is currently %s%s at %.0f km/h.\n\nLast GPS update: %s.%s",
                name, state, coordinates, speed, relative(data.path("lastUpdated").asText()), battery);
    }

    private String vehiclesByState(String intent, JsonNode data) {
        String wanted = switch (intent) {
            case "moving_vehicles" -> "moving";
            case "idle_vehicles" -> "idling";
            case "offline_vehicles" -> "offline";
            case "online_vehicles" -> "online";
            default -> "stopped";
        };
        List<String> rows = new ArrayList<>();
        for (JsonNode vehicle : data.path("vehicles")) {
            String state = vehicle.path("status").asText();
            boolean match = "online".equals(wanted) ? !"offline".equals(state) : wanted.equals(state);
            if (match) rows.add("• " + vehicle.path("vehicleName").asText() + " — " + state
                    + ", " + Math.round(vehicle.path("speedKph").asDouble()) + " km/h");
        }
        if (rows.isEmpty()) return "No " + wanted + " vehicles were found in the latest fleet data.";
        return rows.size() + " " + wanted + " vehicle" + (rows.size() == 1 ? "" : "s") + ":\n\n" + String.join("\n", rows);
    }

    private String fleet(JsonNode data, String period) {
        return "Fleet summary" + (period == null ? "" : " for " + period.replace('_', ' ')) + ":\n\n"
                + "• Total assets: " + data.path("total").asInt() + "\n"
                + "• Moving: " + data.path("moving").asInt() + "\n"
                + "• Idling: " + data.path("idling").asInt() + "\n"
                + "• Offline: " + data.path("offline").asInt();
    }

    private String trips(JsonNode data, String intent) {
        JsonNode rows = data.path("trips");
        if (rows.isEmpty()) return "No trip records were found for the selected period.";
        List<String> lines = new ArrayList<>();
        for (JsonNode trip : rows) lines.add("• " + trip.path("vehicleName").asText() + " — "
                + trip.path("status").asText() + ", started " + trip.path("startedAt").asText());
        String note = "distance_travelled".equals(intent) ? "\n\nDistance is unavailable in the current trip records." : "";
        return "Recent trips:\n\n" + String.join("\n", lines) + note;
    }

    private String fuel(JsonNode data) {
        List<String> lines = new ArrayList<>();
        for (JsonNode row : data.path("latestReadings")) {
            String level = row.path("fuelLevelPct").isNumber() ? row.path("fuelLevelPct").asText() + "%" : "not reported";
            String liters = row.path("fuelLiters").isNumber() ? " / " + row.path("fuelLiters").asText() + " L" : "";
            lines.add("• " + row.path("vehicleName").asText() + " — " + level + liters);
        }
        return lines.isEmpty() ? "No fuel sensor data is available." : "Latest fuel readings:\n\n" + String.join("\n", lines);
    }

    private String maintenance(JsonNode data, String intent) {
        List<String> lines = new ArrayList<>();
        for (JsonNode row : data.path("records")) {
            if ("maintenance_due".equals(intent) && "COMPLETED".equalsIgnoreCase(row.path("status").asText())) continue;
            lines.add("• " + row.path("vehicle").asText() + " — " + row.path("task").asText()
                    + " (" + row.path("status").asText() + ", due " + row.path("dueDate").asText() + ")");
        }
        return lines.isEmpty() ? "No matching maintenance tasks were found." : "Maintenance status:\n\n" + String.join("\n", lines);
    }

    private String alerts(JsonNode data, String intent) {
        List<String> lines = new ArrayList<>();
        String required = alertType(intent);
        for (JsonNode row : data.path("alerts")) {
            if (required != null && !row.path("type").asText().contains(required)) continue;
            lines.add("• " + row.path("vehicleName").asText() + " — " + row.path("type").asText().replace('_', ' ')
                    + " (" + row.path("severity").asText().toLowerCase(Locale.ROOT) + ")");
        }
        return lines.isEmpty() ? "No matching active alerts were found." : "Active alerts:\n\n" + String.join("\n", lines);
    }

    private String alertType(String intent) {
        return switch (intent) {
            case "speeding_events" -> "SPEED";
            case "harsh_braking" -> "BRAK";
            case "harsh_acceleration" -> "ACCEL";
            case "geofence_entry" -> "GEOFENCE_ENTRY";
            case "geofence_exit" -> "GEOFENCE_EXIT";
            case "geofence_status", "geofence_violations" -> "GEOFENCE";
            default -> null;
        };
    }

    private String relative(String value) {
        try {
            long seconds = Math.max(0, Duration.between(Instant.parse(value), Instant.now()).toSeconds());
            if (seconds < 60) return seconds + " seconds ago";
            if (seconds < 3600) return seconds / 60 + " minutes ago";
            return seconds / 3600 + " hours ago";
        } catch (Exception ignored) { return value.isBlank() ? "unavailable" : value; }
    }
}
