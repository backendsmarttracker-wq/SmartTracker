package com.trackpro.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "trackpro.dashcam.streaming")
public record DashcamStreamingProperties(
        boolean enabled,
        String baseUrl,
        String username,
        String password,
        int telemetryPort,
        int videoPort
) {}
