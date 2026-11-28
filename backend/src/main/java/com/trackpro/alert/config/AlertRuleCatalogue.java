package com.trackpro.alert.config;

import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertRuleConditions;
import java.util.*;

/** Single source for the alert-rule type catalogue served at /api/v1/alert-rules/types and the seeded defaults. */
public final class AlertRuleCatalogue {
    private AlertRuleCatalogue() {}

    public static final String DRIVING = "Driving", ZONES = "Zones & places", IGNITION = "Ignition & movement",
            SECURITY = "Security & tamper", POWER = "Power & battery", DEVICE = "Device & signal",
            FUEL = "Fuel & sensors", MAINTENANCE = "Maintenance", VIDEO = "Video";

    public record TypeInfo(AlertType type, String label, String category, AlertSeverity severity,
                           List<String> conditionFields, AlertRuleConditions defaults, String description,
                           boolean enabledByDefault) {}

    private static final Map<AlertType, TypeInfo> TYPES = new LinkedHashMap<>();

    private static AlertRuleConditions speed(double v) { return new AlertRuleConditions(v, null, null, null, null, null, null); }
    private static AlertRuleConditions minutes(int v) { return new AlertRuleConditions(null, v, null, null, null, null, null); }
    private static AlertRuleConditions voltage(double v) { return new AlertRuleConditions(null, null, v, null, null, null, null); }
    private static AlertRuleConditions percent(double v) { return new AlertRuleConditions(null, null, null, v, null, null, null); }

    private static void add(AlertType type, String label, String category, AlertSeverity severity, List<String> fields,
                            AlertRuleConditions defaults, boolean enabled, String description) {
        var all = new ArrayList<>(fields);
        all.add("schedule");
        TYPES.put(type, new TypeInfo(type, label, category, severity, List.copyOf(all), defaults, description, enabled));
    }

    static {
        var none = AlertRuleConditions.EMPTY;
        add(AlertType.OVERSPEED, "Overspeed", DRIVING, AlertSeverity.HIGH, List.of("speedKph"), speed(100), true,
                "Vehicle exceeds the speed limit for a sustained period.");
        add(AlertType.HARSH_BRAKE, "Harsh braking", DRIVING, AlertSeverity.MEDIUM, List.of(), none, true,
                "Sudden deceleration reported by the tracker or derived from speed.");
        add(AlertType.HARSH_ACCEL, "Harsh acceleration", DRIVING, AlertSeverity.MEDIUM, List.of(), none, true,
                "Sudden acceleration reported by the tracker or derived from speed.");
        add(AlertType.HARSH_CORNERING, "Harsh cornering", DRIVING, AlertSeverity.MEDIUM, List.of(), none, false,
                "Sharp turn taken at speed.");
        add(AlertType.CRASH, "Crash", DRIVING, AlertSeverity.CRITICAL, List.of(), none, true,
                "Collision detected by the tracker.");
        add(AlertType.IMPACT, "Impact", DRIVING, AlertSeverity.HIGH, List.of(), none, false,
                "Impact or bump detected by the tracker.");
        add(AlertType.GEOFENCE_ENTER, "Zone entry", ZONES, AlertSeverity.LOW, List.of("geofenceIds"), none, true,
                "Vehicle enters a zone (all zones, or the selected ones).");
        add(AlertType.GEOFENCE_EXIT, "Zone exit", ZONES, AlertSeverity.LOW, List.of("geofenceIds"), none, true,
                "Vehicle leaves a zone (all zones, or the selected ones).");
        add(AlertType.POI_ENTER, "Place arrival", ZONES, AlertSeverity.LOW, List.of("placeIds"), none, true,
                "Vehicle arrives within the radius of a place (all places, or the selected ones).");
        add(AlertType.POI_EXIT, "Place departure", ZONES, AlertSeverity.LOW, List.of("placeIds"), none, true,
                "Vehicle leaves the radius of a place (all places, or the selected ones).");
        add(AlertType.IDLE_EXCEEDED, "Excessive idling", IGNITION, AlertSeverity.LOW, List.of("minutes"), minutes(20), true,
                "Ignition on while stationary for longer than the set minutes.");
        add(AlertType.IGNITION_ON, "Ignition on", IGNITION, AlertSeverity.LOW, List.of(), none, true,
                "Ignition switched on.");
        add(AlertType.IGNITION_OFF, "Ignition off", IGNITION, AlertSeverity.LOW, List.of(), none, true,
                "Ignition switched off.");
        add(AlertType.IGNITION_ANOMALY, "Ignition anomaly", IGNITION, AlertSeverity.MEDIUM, List.of(), none, false,
                "Movement or ignition state that does not match the expected pattern.");
        add(AlertType.UNEXPECTED_MOVEMENT, "Unexpected movement", IGNITION, AlertSeverity.HIGH, List.of(), none, false,
                "Vehicle moves while the ignition is off.");
        add(AlertType.VIBRATION_SHOCK, "Vibration / shock", SECURITY, AlertSeverity.MEDIUM, List.of(), none, false,
                "Vibration or shock sensed while parked.");
        add(AlertType.SOS, "SOS / panic", SECURITY, AlertSeverity.CRITICAL, List.of(), none, true,
                "Panic button pressed.");
        add(AlertType.DOOR_OPEN, "Door open", SECURITY, AlertSeverity.MEDIUM, List.of(), none, false,
                "Door sensor opened.");
        add(AlertType.POWER_CUT, "Power cut", POWER, AlertSeverity.CRITICAL, List.of(), none, true,
                "Tracker disconnected from the vehicle battery.");
        add(AlertType.LOW_EXTERNAL_BATTERY, "Low vehicle battery", POWER, AlertSeverity.HIGH, List.of("voltage"), voltage(11.5), true,
                "Vehicle battery voltage drops below the set volts.");
        add(AlertType.LOW_INTERNAL_BATTERY, "Low tracker battery", POWER, AlertSeverity.MEDIUM, List.of("voltage"), voltage(3.6), false,
                "Tracker backup battery drops below the set volts.");
        add(AlertType.GPS_SIGNAL_LOSS, "GPS signal loss", DEVICE, AlertSeverity.MEDIUM, List.of("minutes"), minutes(5), false,
                "Tracker loses its GPS fix.");
        add(AlertType.LOW_GPS_SIGNAL, "Low GPS signal", DEVICE, AlertSeverity.LOW, List.of(), none, false,
                "Only a few satellites are visible.");
        add(AlertType.DASHCAM_ALERT, "Dashcam alert", VIDEO, AlertSeverity.MEDIUM, List.of(), none, true,
                "Event raised by a video telematics camera.");
        add(AlertType.ANTENNA_CUT, "Antenna cut", SECURITY, AlertSeverity.HIGH, List.of(), none, true,
                "GPS or GSM antenna disconnected or cut.");
        add(AlertType.LICENCE_EXPIRY, "Licence expiry", DEVICE, AlertSeverity.MEDIUM, List.of(), none, true,
                "A vehicle licence expires within 30, 14, 7 or 1 days, or has entered its grace period.");
        add(AlertType.LICENCE_RENEWAL_FAILED, "Licence renewal failed", DEVICE, AlertSeverity.HIGH, List.of(), none, true,
                "Automatic renewal found no spare seat of the same plan; add or delegate seats before the grace period ends.");
        add(AlertType.SERVICE_DUE, "Service due", MAINTENANCE, AlertSeverity.LOW, List.of(), none, true,
                "Scheduled maintenance is due.");
        add(AlertType.TEMPERATURE_ALERT, "Temperature", FUEL, AlertSeverity.MEDIUM, List.of(), none, false,
                "Temperature sensor out of range.");
        add(AlertType.WEIGHT_LOAD_CHANGE, "Load change", FUEL, AlertSeverity.MEDIUM, List.of(), none, false,
                "Weight sensor reports a load change.");
        add(AlertType.DEVICE_OFFLINE, "Device offline", DEVICE, AlertSeverity.MEDIUM, List.of("minutes"), minutes(60), true,
                "No data received from the tracker for longer than the set minutes.");
        add(AlertType.LOW_FUEL, "Low fuel", FUEL, AlertSeverity.LOW, List.of("percent"), percent(15), true,
                "Fuel level drops below the set percent.");
        add(AlertType.FUEL_REFUEL, "Confirmed refuel", FUEL, AlertSeverity.LOW, List.of(), none, true,
                "A tank increase has sufficient confirmation evidence.");
        add(AlertType.FUEL_DRAINAGE, "Fuel drainage", FUEL, AlertSeverity.HIGH, List.of("percent"), percent(10), true,
                "Fuel drops by more than the set percent while stationary.");
        add(AlertType.DEVICE_TAMPER, "Device tamper", SECURITY, AlertSeverity.HIGH, List.of(), none, true,
                "Tracker casing opened or the device was tampered with.");
        add(AlertType.TOWING, "Towing", SECURITY, AlertSeverity.HIGH, List.of(), none, true,
                "Vehicle moved with the ignition off, as if towed.");
        add(AlertType.GPS_JAMMING, "GPS jamming", DEVICE, AlertSeverity.HIGH, List.of(), none, false,
                "Tracker reports GPS jamming.");
        add(AlertType.POWER_RESTORED, "Power restored", POWER, AlertSeverity.LOW, List.of(), none, false,
                "Tracker reconnected to the vehicle battery.");
        for(var type:AlertType.values())if(type.name().startsWith("VIDEO_")){
            String label=type.name().substring(6).toLowerCase(Locale.ROOT).replace('_',' ');label=Character.toUpperCase(label.charAt(0))+label.substring(1);
            add(type,label,VIDEO,type==AlertType.VIDEO_FORWARD_COLLISION||type==AlertType.VIDEO_PEDESTRIAN_COLLISION?AlertSeverity.CRITICAL:type==AlertType.VIDEO_SMOKING?AlertSeverity.MEDIUM:AlertSeverity.HIGH,List.of(),none,true,"Recorder-reported "+label.toLowerCase(Locale.ROOT)+"; configure recipients and cooldown in the alert rule.");
        }
    }

    /** Every enum value has an entry; a value added later without a catalogue row gets a neutral, opt-in entry. */
    public static TypeInfo of(AlertType type) {
        var info = TYPES.get(type);
        if (info != null) return info;
        String label = type.name().charAt(0) + type.name().substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
        return new TypeInfo(type, label, DEVICE, AlertSeverity.MEDIUM, List.of("schedule"), AlertRuleConditions.EMPTY, label + ".", false);
    }

    public static List<TypeInfo> all() {
        return Arrays.stream(AlertType.values()).map(AlertRuleCatalogue::of).toList();
    }
}
