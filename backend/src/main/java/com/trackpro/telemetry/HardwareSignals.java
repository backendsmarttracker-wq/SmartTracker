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
