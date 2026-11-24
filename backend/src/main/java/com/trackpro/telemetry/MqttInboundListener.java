package com.trackpro.telemetry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.config.TelemetryProperties;
import com.trackpro.service.DashcamService;
import java.time.Instant;
import org.eclipse.paho.client.mqttv3.IMqttClient;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Subscribes to inbound MQTT topics from field devices that publish JSON directly
 * (e.g. MQTT-native sensors, dashcams with WiFi).
 *
 * Supported topics:
 *   trackpro/ingress/{imei}/gps       — GPS fix
 *   trackpro/ingress/{imei}/fuel      — fuel sensor reading
 *   trackpro/ingress/{imei}/dashcam   — dashcam AI, status, and media event
 */
@Component
@ConditionalOnBean(IMqttClient.class)
public class MqttInboundListener {

    private static final Logger log = LoggerFactory.getLogger(MqttInboundListener.class);
    private static final String INGRESS="trackpro/ingress";
    private static final java.util.regex.Pattern TOPIC=java.util.regex.Pattern.compile("^trackpro/ingress/([A-Za-z0-9_-]{5,32})/(gps|fuel|dashcam)$");
    private static final int MAX_PAYLOAD=65536;
    static final int MAX_TRANSIENT_FAILURES=10;
    private final java.util.concurrent.ConcurrentMap<String,Integer> transientFailures=new java.util.concurrent.ConcurrentHashMap<>();

    private final IMqttClient mqttClient;
    private final TelemetryService telemetryService;
    private final TelemetryProperties props;
    private final ObjectMapper objectMapper;
    private final DashcamService dashcamService;

    @Autowired
    public MqttInboundListener(
            IMqttClient mqttClient,
            TelemetryService telemetryService,
            TelemetryProperties props,
            ObjectMapper objectMapper,
            DashcamService dashcamService
    ) {
        this.mqttClient = mqttClient;
        this.telemetryService = telemetryService;
        this.props = props;
        this.objectMapper = objectMapper.copy();
        this.objectMapper.getFactory().setStreamReadConstraints(com.fasterxml.jackson.core.StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(8192).maxNumberLength(64).build());
        this.dashcamService = dashcamService;
    }

    @EventListener(ContextRefreshedEvent.class)
    public void subscribeOnStartup() {
        String prefix = INGRESS;
        String wildcard = prefix + "/+/gps";
        String fuelWildcard = prefix + "/+/fuel";
        String dashcamWildcard = prefix + "/+/dashcam";
        try {
            mqttClient.subscribe(wildcard, 1, this::handleGps);
            mqttClient.subscribe(fuelWildcard, 1, this::handleFuel);
            mqttClient.subscribe(dashcamWildcard, 1, this::handleDashcam);
            log.info("MQTT subscribed to {}, {} and {}", wildcard, fuelWildcard, dashcamWildcard);
        } catch (MqttException e) {
            log.error("MQTT subscription failed: {}", e.getMessage(), e);
        }
    }

    private void handleDashcam(String topic, org.eclipse.paho.client.mqttv3.MqttMessage message) {
        String imei = extractImei(topic, "dashcam");
        if (imei == null) { rejected("dashcam", "unexpected topic"); return; }
        JsonNode json = parse("dashcam", message);
        if (json == null) return;
        deliver("dashcam", topic, message, () -> { dashcamService.ingestMqttEvent(imei, json); return Boolean.TRUE; });
    }

    /**
     * GPS frames carrying a position must include the device capture time ("ts", ISO-8601 or epoch seconds/millis).
     * A positioned frame without it is rejected: stamping it with server time would make it look newer than the
     * device's next real fix and hide that fix from latest-position reads. Position-less status frames without a
     * timestamp are accepted with server receipt time (and therefore no idempotency identity).
     */
    private void handleGps(String topic, org.eclipse.paho.client.mqttv3.MqttMessage message) {
        String imei = extractImei(topic, "gps");
        if (imei == null) { rejected("gps", "unexpected topic"); return; }
        JsonNode json = parse("gps", message);
        if (json == null) return;
        Instant eventTime;
        try { eventTime = parseInstant(json, "ts"); }
        catch (IllegalArgumentException | java.time.DateTimeException malformed) { rejected("gps", "invalid device timestamp"); return; }
        Double latitude = getDouble(json, "lat"), longitude = getDouble(json, "lon");
        if (eventTime == null && (latitude != null || longitude != null)) { rejected("gps", "position without device timestamp"); return; }

        DeviceFrame frame = DeviceFrame.builder()
                .imei(imei)
                .powerCut(HardwareSignals.powerCut(json))
                .alarm(HardwareSignals.alarm(json))
                .gpsFix(HardwareSignals.gpsFix(json))
                .eventTime(eventTime)
                .latitude(latitude)
                .longitude(longitude)
                .altitudeM(getDouble(json, "alt"))
                .speedKph(getDouble(json, "speed"))
                .headingDeg(getDouble(json, "heading"))
                .satellites(satelliteCount(json))
                .ignition(getBool(json, "ign"))
                .voltageMv(getInt(json, "voltage"))
                .gsmSignal(getInt(json, "gsm"))
                .fuelLevelPct(doubleValue(json, "fuel_level_pct", "fuelLevelPct", "fuel_pct"))
                .rawPayload(new String(message.getPayload(), java.nio.charset.StandardCharsets.UTF_8))
                .build();
        deliver("gps", topic, message, () -> telemetryService.ingestTelemetry(frame));
    }

    /** Fuel samples must carry the device capture time ("ts"); it also forms the sample's idempotency identity. */
    private void handleFuel(String topic, org.eclipse.paho.client.mqttv3.MqttMessage message) {
        String imei = extractImei(topic, "fuel");
        if (imei == null) { rejected("fuel", "unexpected topic"); return; }
        JsonNode json = parse("fuel", message);
        if (json == null) return;
        Instant sampleTime;
        try { sampleTime = parseInstant(json, "ts"); }
        catch (IllegalArgumentException | java.time.DateTimeException malformed) { rejected("fuel", "invalid device timestamp"); return; }
        if (sampleTime == null) { rejected("fuel", "missing device timestamp"); return; }
        deliver("fuel", topic, message, () -> telemetryService.ingestFuelPacket(
                imei,
                textValue(json, "sensor_mac", "mac"),
                intValue(json, "raw_level", "level"),
                doubleValue(json, "level_pct", "fuelLevelPct", "fuel_pct"),
                doubleValue(json, "liters", "fuelLiters", "fuel_liters"),
                doubleValue(json, "temp_c", "temperatureC", "temperature"),
                intValue(json, "sensor_battery_mv", "battery_mv", "vbat_mv"),
                json.hasNonNull("tank_id") ? json.get("tank_id").asText() : null,
                sampleTime));
    }

    private JsonNode parse(String kind, org.eclipse.paho.client.mqttv3.MqttMessage message) {
        try { return readObject(message); }
        catch (java.io.IOException | IllegalArgumentException malformed) { rejected(kind, "malformed or oversized payload"); return null; }
    }

    /**
     * Returning acknowledges the message (Paho sends PUBACK after the callback returns). Permanent rejects are
     * logged and acknowledged. Transient failures (database, transaction or other unexpected runtime errors) are
     * rethrown: Paho then drops the connection without acknowledging, and because the session is persistent
     * (cleanSession=false) with automatic reconnect, the broker redelivers. A message that keeps failing
     * transiently is acknowledged after MAX_TRANSIENT_FAILURES attempts so one message cannot stall the session.
     */
    private void deliver(String kind, String topic, org.eclipse.paho.client.mqttv3.MqttMessage message, java.util.function.Supplier<Object> action) {
        String identity = kind + ":" + com.trackpro.security.TokenHasher.sha256Hex(topic + "|" + new String(message.getPayload(), java.nio.charset.StandardCharsets.UTF_8));
        try {
            Object stored = action.get();
            transientFailures.remove(identity);
            if (stored == null) rejected(kind, "unregistered device");
        } catch (RuntimeException failure) {
            if (isPermanent(failure)) { transientFailures.remove(identity); rejected(kind, failure.getClass().getSimpleName()); return; }
            if (transientFailures.size() > 1000) transientFailures.clear();
            int attempts = transientFailures.merge(identity, 1, Integer::sum);
            if (attempts >= MAX_TRANSIENT_FAILURES) {
                transientFailures.remove(identity);
                log.error("MQTT {} message dropped after {} failed storage attempts ({})", kind, attempts, failure.getClass().getSimpleName());
                return;
            }
            log.warn("MQTT {} message not acknowledged; storage failed ({}), broker will redeliver", kind, failure.getClass().getSimpleName());
            throw failure;
        }
    }

    /** Failures that a redelivery of the same message cannot fix. Everything else is treated as transient. */
    static boolean isPermanent(RuntimeException failure) {
        return failure instanceof IllegalArgumentException
                || failure instanceof java.time.DateTimeException
                || failure instanceof com.trackpro.exception.BadRequestException
                || failure instanceof com.trackpro.exception.NotFoundException;
    }

    private void rejected(String kind, String reason) {
        log.warn("Rejected MQTT {} message ({})", kind, reason);
    }

    private Integer satelliteCount(JsonNode node) {
        JsonNode value = node.hasNonNull("sats") ? node.get("sats") : node.path("satellites");
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 0) return null;
        return value.asInt();
    }

    private String extractImei(String topic,String kind) {
        var match=TOPIC.matcher(topic);
        return match.matches()&&match.group(2).equals(kind)?match.group(1):null;
    }

    private JsonNode readObject(org.eclipse.paho.client.mqttv3.MqttMessage message)throws java.io.IOException {
        byte[] bytes=message.getPayload();
        if(bytes.length==0||bytes.length>MAX_PAYLOAD)throw new IllegalArgumentException("MQTT payload size exceeds limit");
        JsonNode json=objectMapper.readTree(bytes);
        if(json==null||!json.isObject())throw new IllegalArgumentException("MQTT payload must be an object");
        return json;
    }

    /** Device capture time, or null when absent. A present but unparseable value throws (malformed payload). */
    static Instant parseInstant(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (value.isIntegralNumber() && value.canConvertToLong()) {
            long raw = value.longValue();
            if (raw <= 0) throw new IllegalArgumentException("Invalid device timestamp");
            return raw >= 100_000_000_000L ? Instant.ofEpochMilli(raw) : Instant.ofEpochSecond(raw);
        }
        if (!value.isTextual()) throw new IllegalArgumentException("Invalid device timestamp");
        return Instant.parse(value.asText());
    }

    private Double getDouble(JsonNode node, String field) {
        return node.has(field) ? node.get(field).asDouble() : null;
    }

    private Integer getInt(JsonNode node, String field) {
        return node.has(field) ? node.get(field).asInt() : null;
    }

    private Boolean getBool(JsonNode node, String field) {
        return node.has(field) ? node.get(field).asBoolean() : null;
    }

    private Integer intValue(JsonNode node, String... fields) {
        for (String field : fields) if (node.hasNonNull(field)) return node.get(field).asInt();
        return null;
    }

    private Double doubleValue(JsonNode node, String... fields) {
        for (String field : fields) if (node.hasNonNull(field)) return node.get(field).asDouble();
        return null;
    }

    private String textValue(JsonNode node, String... fields) {
        for (String field : fields) if (node.hasNonNull(field)) return node.get(field).asText();
        return null;
    }
}
