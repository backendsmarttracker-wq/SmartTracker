package com.trackpro.telemetry;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Set;

/** Only explicit hardware states are accepted; missing/invalid states remain unknown. */
public final class HardwareSignals {
    private HardwareSignals() {}
    public static Boolean powerCut(JsonNode json) {
        Boolean explicit = bool(json, "power_cut", "powerCut");
        if (explicit != null) return explicit;
        Boolean connected = bool(json, "external_power_connected", "externalPowerConnected");
        if (connected != null) return !connected;
        return alarm(json.path("alarm"), Set.of("powercut", "externalpowerdisconnected")) ? true : null;
    }
    public static Boolean gpsFix(JsonNode json) {
        Boolean fix = bool(json, "gps_fix", "gpsFix", "valid");
        if (fix != null) return fix;
        return alarm(json.path("alarm"), Set.of("gpssignalloss", "gpslost", "nogps")) ? false : null;
    }
    /**
     * Typed alarms from an explicit "alarm" token or token list (e.g. "sos", ["powerCut","tow"]). Boolean fields
     * such as "sos": false are never read as alarms, so a cleared flag cannot raise one.
     */
    public static String alarm(JsonNode json) {
        var alarms = java.util.EnumSet.noneOf(DeviceAlarm.class);
        collect(json.path("alarm"), alarms);
        return DeviceAlarm.join(alarms);
    }
    private static void collect(JsonNode value, java.util.Set<DeviceAlarm> alarms) {
        if (value.isArray()) { for (JsonNode item : value) collect(item, alarms); return; }
        if (!value.isTextual()) return;
        for (String token : value.asText().split(",")) {
            DeviceAlarm alarm = ALARM_TOKENS.get(token.replaceAll("[^a-zA-Z]", "").toLowerCase(java.util.Locale.ROOT));
            if (alarm != null) alarms.add(alarm);
        }
    }
    private static final java.util.Map<String, DeviceAlarm> ALARM_TOKENS = java.util.Map.ofEntries(
            java.util.Map.entry("sos", DeviceAlarm.SOS), java.util.Map.entry("panic", DeviceAlarm.SOS),
            java.util.Map.entry("powercut", DeviceAlarm.POWER_CUT), java.util.Map.entry("externalpowerdisconnected", DeviceAlarm.POWER_CUT),
            java.util.Map.entry("powerrestored", DeviceAlarm.POWER_RESTORED),
            java.util.Map.entry("vibration", DeviceAlarm.SHOCK), java.util.Map.entry("shock", DeviceAlarm.SHOCK),
            java.util.Map.entry("tampering", DeviceAlarm.TAMPER), java.util.Map.entry("tamper", DeviceAlarm.TAMPER), java.util.Map.entry("removing", DeviceAlarm.TAMPER),
            java.util.Map.entry("tow", DeviceAlarm.TOWING), java.util.Map.entry("towing", DeviceAlarm.TOWING),
            java.util.Map.entry("jamming", DeviceAlarm.JAMMING),
            java.util.Map.entry("lowbattery", DeviceAlarm.LOW_BATTERY),
            java.util.Map.entry("door", DeviceAlarm.DOOR), java.util.Map.entry("dooropen", DeviceAlarm.DOOR),
            java.util.Map.entry("accident", DeviceAlarm.CRASH), java.util.Map.entry("crash", DeviceAlarm.CRASH),
            java.util.Map.entry("gpsantennacut", DeviceAlarm.ANTENNA_CUT), java.util.Map.entry("antennacut", DeviceAlarm.ANTENNA_CUT),
            java.util.Map.entry("poweroff", DeviceAlarm.POWER_OFF));
    private static boolean alarm(JsonNode value, Set<String> accepted) {
        if (value.isArray()) { for (JsonNode item : value) if (alarm(item, accepted)) return true; }
        return value.isTextual() && accepted.contains(value.asText().replaceAll("[^a-zA-Z]", "").toLowerCase(java.util.Locale.ROOT));
    }
    private static Boolean bool(JsonNode json, String... fields) {
        for (String field : fields) {
            JsonNode v = json.path(field);
            if (v.isBoolean()) return v.booleanValue();
            if (v.isIntegralNumber() && v.canConvertToInt() && (v.intValue() == 0 || v.intValue() == 1)) return v.intValue() == 1;
            if (v.isTextual() && (v.asText().equalsIgnoreCase("true") || v.asText().equalsIgnoreCase("false"))) return Boolean.parseBoolean(v.asText());
        }
        return null;
    }
}
