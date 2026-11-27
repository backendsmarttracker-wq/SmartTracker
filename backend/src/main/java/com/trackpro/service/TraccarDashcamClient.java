package com.trackpro.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.config.DashcamStreamingProperties;
import com.trackpro.exception.BadRequestException;
import java.util.Map;
import java.time.Instant;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

@Component
public class TraccarDashcamClient {
    private final DashcamStreamingProperties properties;
    private final RestClient client;

    public TraccarDashcamClient(DashcamStreamingProperties properties) {
        this.properties = properties;
        this.client = RestClient.builder().messageConverters(list->list.add(0,new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter()))
                .baseUrl(properties.baseUrl())
                .defaultHeaders(headers -> headers.setBasicAuth(properties.username(), properties.password()))
                .build();
    }

    public boolean enabled() { return properties.enabled(); }

    public long ensureDevice(String imei, String name, String model) {
        requireEnabled();
        Long existingId = findDeviceId(imei);
        if (existingId != null) return existingId;

        try {
            JsonNode created = client.post().uri("/api/devices")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("name", name, "uniqueId", imei, "model", model == null ? "MC202P" : model,
                            "category", "camera", "attributes", Map.of()))
                    .retrieve().body(JsonNode.class);
            if (created == null || created.path("id").asLong() <= 0) {
                throw new BadRequestException("Dashcam video gateway did not create the device");
            }
            return created.path("id").asLong();
        } catch (RestClientResponseException exception) {
            // Traccar can auto-register a terminal before it is visible through a filtered query.
            Long autoRegisteredId = findDeviceId(imei);
            if (autoRegisteredId != null) return autoRegisteredId;
            throw exception;
        }
    }

    private Long findDeviceId(String uniqueId) {
        JsonNode devices = client.get().uri(uri -> uri.path("/api/devices").queryParam("all", true).build())
                .retrieve().body(JsonNode.class);
        if (devices == null || !devices.isArray()) return null;
        for (JsonNode device : devices) {
            if (uniqueId.equals(device.path("uniqueId").asText())) {
                long id = device.path("id").asLong();
                return id > 0 ? id : null;
            }
        }
        return null;
    }

    public GatewayDeviceState deviceState(String uniqueId, String name, String model) {
        long id = ensureDevice(uniqueId, name, model);
        JsonNode device = client.get().uri("/api/devices/{id}", id)
                .retrieve().body(JsonNode.class);
        if (device == null) return new GatewayDeviceState(false, null);
        Instant lastUpdate = null;
        if (device.hasNonNull("lastUpdate")) {
            try { lastUpdate = Instant.parse(device.get("lastUpdate").asText()); } catch (Exception ignored) { }
        }
        return new GatewayDeviceState("online".equalsIgnoreCase(device.path("status").asText()), lastUpdate);
    }

    public void start(long traccarDeviceId, int channel) {
        sendCommand(traccarDeviceId, "videoStart", channel);
    }

    public void stop(long traccarDeviceId, int channel) {
        sendCommand(traccarDeviceId, "videoStop", channel);
    }

    public JsonNode latestPositions(long traccarDeviceId) {
        requireEnabled();
        return client.get().uri(uri -> uri.path("/api/positions").queryParam("deviceId", traccarDeviceId).build())
                .retrieve().body(JsonNode.class);
    }

    public byte[] playlist(long traccarDeviceId, int channel) {
        requireEnabled();
        return client.get().uri("/api/stream/{deviceId}/{channel}/live.m3u8", traccarDeviceId, channel)
                .retrieve().body(byte[].class);
    }

    public byte[] segment(long traccarDeviceId, int channel, int index) {
        requireEnabled();
        return client.get().uri("/api/stream/{deviceId}/{channel}/{index}.ts", traccarDeviceId, channel, index)
                .retrieve().body(byte[].class);
    }

    private void sendCommand(long deviceId, String type, int channel) {
        requireEnabled();
        try {
            client.post().uri("/api/commands/send")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("deviceId", deviceId, "type", type,
                            "attributes", Map.of("index", channel)))
                    .retrieve().toBodilessEntity();
        } catch (RestClientResponseException exception) {
            String response = exception.getResponseBodyAsString();
            String reason = response == null || response.isBlank() ? exception.getStatusText() : response;
            throw new BadRequestException("Camera rejected " + type + " command: " + reason);
        }
    }

    private void requireEnabled() {
        if (!enabled()) throw new BadRequestException("Dashcam live streaming is not configured");
    }

    public record GatewayDeviceState(boolean online, Instant lastUpdate) {}
}
