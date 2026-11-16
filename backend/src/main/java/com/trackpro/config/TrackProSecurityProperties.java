package com.trackpro.config;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "trackpro.security.jwt")
public record TrackProSecurityProperties(
        String issuer,
        String secret,
        Duration accessTokenTtl,
        Duration refreshTokenTtl,
        String keyId,
        Map<String,String> previousKeys
) {
    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public TrackProSecurityProperties {}
    public TrackProSecurityProperties(String issuer,String secret,Duration accessTokenTtl,Duration refreshTokenTtl) {
        this(issuer,secret,accessTokenTtl,refreshTokenTtl,"current",Map.of());
    }
    @Override public String toString() { return "TrackProSecurityProperties[redacted]"; }
}
