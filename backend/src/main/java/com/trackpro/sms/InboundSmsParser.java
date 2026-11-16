package com.trackpro.sms;

import com.trackpro.sms.dto.DeviceStatusReply;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class InboundSmsParser {

    public DeviceStatusReply parse(String rawText, String manufacturer) {
        if (rawText == null || rawText.isBlank()) {
            return unknown(rawText);
        }
        if (manufacturer == null) {
            return parseGeneric(rawText);
        }
        return switch (manufacturer.toUpperCase().trim()) {
            case "TELTONIKA" -> parseTeltonika(rawText);
            case "CONCOX"    -> parseConcox(rawText);
            default          -> parseGeneric(rawText);
        };
    }

    // Teltonika FMB example:
    // "Latitude:6.450123 Longitude:3.391234 Speed:0 I/O:1 Bat:100% GSM:5"
    private DeviceStatusReply parseTeltonika(String text) {
        Double lat   = extractDouble(text, "Latitude[:\\s]+([-\\d.]+)");
        Double lon   = extractDouble(text, "Longitude[:\\s]+([-\\d.]+)");
        Integer spd  = extractInt(text,   "Speed[:\\s]+(\\d+)");
        Integer bat  = extractInt(text,   "Bat[:\\s]+(\\d+)");
        Integer gsm  = extractInt(text,   "GSM[:\\s]+(\\d)");
        Boolean ign  = extractBoolFlag(text, "I/O[:\\s]+1");
        boolean fix  = lat != null && lon != null;
        return new DeviceStatusReply(lat, lon, spd, ign, bat, null, gsm, fix, text);
    }

    // Concox GT06 example:
    // "lat:6.450123,lon:3.391234,speed:0,acc:0,oil:1,bat:4.1V,gsm:4,gps:A"
    private DeviceStatusReply parseConcox(String text) {
        Double lat   = extractDouble(text, "lat[:\\s]+([-\\d.]+)");
        Double lon   = extractDouble(text, "lon[:\\s]+([-\\d.]+)");
        if (lat == null || lon == null) {
            return parseGeneric(text);
        }
        Integer spd  = extractInt(text,   "speed[:\\s]+(\\d+)");
        Integer gsm  = extractInt(text,   "gsm[:\\s]+(\\d)");
        Boolean acc  = extractBoolFlag(text, "acc[:\\s]*1");
        // battery comes as voltage — convert roughly to percent (3.5–4.2V → 0–100%)
        Double batV  = extractDouble(text, "bat[:\\s]+([-\\d.]+)");
        Integer bat  = batV != null && batV <= 5.0 ? voltageToBatPct(batV) : null;
        Integer batteryVoltageMv = vehicleVoltageMv(batV);
        boolean fix  = text.contains("gps:A") || text.contains("gps:1");
        return new DeviceStatusReply(lat, lon, spd, acc, bat, batteryVoltageMv, gsm, fix, text);
    }

    // Generic fallback — scan for common GPS patterns in any format
    private DeviceStatusReply parseGeneric(String text) {
        double[] mapsCoords = extractGoogleMapsCoords(text);
        Double lat  = mapsCoords != null ? mapsCoords[0] : extractDouble(text, "(?i)lat(?:itude)?[:\\s,]+([-+\\d.]+)");
        Double lon  = mapsCoords != null ? mapsCoords[1] : extractDouble(text, "(?i)lon(?:gitude)?[:\\s,]+([-+\\d.]+)");
        Integer spd = extractInt(text,   "(?i)speed[:\\s,]+(\\d+)");
        Integer gsm = extractInt(text,   "(?i)(?:gsm|rssi_level)[:\\s,]+(\\d+)");
        Integer bat = extractInt(text,   "(?i)bat(?:tery)?(?:\\s+(?!vol\\b)[a-z]+)*[:\\s,]+(\\d+)%");
        Double batV = extractDouble(text, "(?i)(?:bat\\s+vol|battery\\s+voltage|external\\s+voltage|voltage)[:\\s,]+([-+]?\\d+(?:\\.\\d+)?)");
        Integer batteryVoltageMv = vehicleVoltageMv(batV);
        boolean fix = (lat != null && lon != null) || Pattern.compile("(?i)gps\\s*:\\s*(fixed|fix|a|1)").matcher(text).find();
        return new DeviceStatusReply(lat, lon, spd, null, bat, batteryVoltageMv, gsm, fix, text);
    }

    private DeviceStatusReply unknown(String rawText) {
        return new DeviceStatusReply(null, null, null, null, null, null, null, false, rawText);
    }

    private Double extractDouble(String text, String pattern) {
        try {
            Matcher m = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE).matcher(text);
            if (m.find()) return Double.parseDouble(m.group(1));
        } catch (Exception ignored) {}
        return null;
    }

    private Integer extractInt(String text, String pattern) {
        try {
            Matcher m = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE).matcher(text);
            if (m.find()) return Integer.parseInt(m.group(1));
        } catch (Exception ignored) {}
        return null;
    }

    private Boolean extractBoolFlag(String text, String pattern) {
        return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE).matcher(text).find();
    }

    private double[] extractGoogleMapsCoords(String text) {
        try {
            String compact = text.replaceAll("\\s+", "");
            Matcher m = Pattern.compile("(?i)(?:maps\\?q=|[?&]q=)([-+]?\\d+(?:\\.\\d+)?),([-+]?\\d+(?:\\.\\d+)?)").matcher(compact);
            if (m.find()) return new double[]{Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2))};
        } catch (Exception ignored) {}
        return null;
    }

    private int voltageToBatPct(double voltage) {
        double min = 3.5, max = 4.2;
        int pct = (int) (((voltage - min) / (max - min)) * 100);
        return Math.max(0, Math.min(100, pct));
    }

    private Integer vehicleVoltageMv(Double volts) {
        if (volts == null || !Double.isFinite(volts) || volts < 6.0 || volts > 100.0) return null;
        return (int) Math.round(volts * 1000.0);
    }
}
