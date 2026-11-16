package com.trackpro.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "trackpro.crm.email")
public record ResendProperties(
        boolean enabled,
        String apiKey,
        String apiUrl,
        String fromName,
        String fromEmail,
        String replyTo,
        String webhookSecret,
        String brandLogoUrl,
        String brandWebsiteUrl
) { }
