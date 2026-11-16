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
        try {
            String imei = extractImei(topic,"dashcam");
            if (imei == null) return;
            dashcamService.ingestMqttEvent(imei, readObject(message));
        } catch (Exception e) {
            log.warn("Rejected MQTT dashcam event");
        }
    }

    private void handleGps(String topic, org.eclipse.paho.client.mqttv3.MqttMessage message) {
        try {
            String imei = extractImei(topic,"gps");
            if (imei == null) return;
            JsonNode json = readObject(message);
            if (json == null || !json.isObject()) return;

            DeviceFrame frame = DeviceFrame.builder()
                    .imei(imei)
                    .powerCut(HardwareSignals.powerCut(json))
                    .gpsFix(HardwareSignals.gpsFix(json))
                    .eventTime(parseInstant(json, "ts"))
                    .latitude(getDouble(json, "lat"))
                    .longitude(getDouble(json, "lon"))
                    .altitudeM(getDouble(json, "alt"))
                    .speedKph(getDouble(json, "speed"))
                    .headingDeg(getDouble(json, "heading"))
                    .satellites(satelliteCount(json))
                    .ignition(getBool(json, "ign"))
                    .voltageMv(getInt(json, "voltage"))
                    .gsmSignal(getInt(json, "gsm"))
                    .fuelLevelPct(doubleValue(json, "fuel_level_pct", "fuelLevelPct", "fuel_pct"))
                    .rawPayload(new String(message.getPayload()))
                    .build();

            telemetryService.ingestTelemetry(frame);
        } catch (Exception e) {
            log.warn("Rejected MQTT GPS event");
        }
    }

    private void handleFuel(String topic, org.eclipse.paho.client.mqttv3.MqttMessage message) {
        try {
            String imei = extractImei(topic,"fuel");
            if (imei == null) return;
            JsonNode json = readObject(message);
            telemetryService.ingestFuelPacket(
                    imei,
                    textValue(json, "sensor_mac", "mac"),
                    intValue(json, "raw_level", "level"),
                    doubleValue(json, "level_pct", "fuelLevelPct", "fuel_pct"),
                    doubleValue(json, "liters", "fuelLiters", "fuel_liters"),
                    doubleValue(json, "temp_c", "temperatureC", "temperature"),
                    intValue(json, "sensor_battery_mv", "battery_mv", "vbat_mv"),
                    json.has("tank_id") ? json.get("tank_id").asText() : null
            );
        } catch (Exception e) {
            log.warn("Rejected MQTT fuel event");
        }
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

    private Instant parseInstant(JsonNode node, String field) {
        if (node.has(field)) {
            try { return Instant.parse(node.get(field).asText()); } catch (Exception ignored) {}
        }
        return Instant.now();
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
