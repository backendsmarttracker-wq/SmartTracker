package com.trackpro.config;

import java.nio.file.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Static safeguards only; a real broker is required to prove authentication and ACL enforcement. */
class BrokerConfigurationTest {
    @Test void shippedConfigRequiresCredentialsAndTlsWithoutPublishing1883()throws Exception {
        String config=Files.readString(Path.of("mosquitto/config/mosquitto.conf"));
        // The single production compose file lives at the repository root (deploy/).
        String compose=Files.readString(Path.of("../deploy/compose.yml"));
        assertTrue(config.contains("allow_anonymous false"));assertFalse(config.contains("allow_anonymous true"));
        assertTrue(config.contains("password_file /mosquitto/secrets/passwd"));assertTrue(config.contains("acl_file /mosquitto/config/acl"));
        assertTrue(config.contains("listener 8883"));assertTrue(config.contains("tls_version tlsv1.2"));
        assertFalse(compose.contains("\"1883:1883\""));assertTrue(compose.contains("\"8883:8883\""));
        String acl=Files.readString(Path.of("mosquitto/config/acl"));
        assertFalse(acl.contains("topic readwrite #"));assertTrue(acl.contains("pattern write trackpro/ingress/%u/gps"));
        assertFalse(acl.contains("pattern read"));
    }
}
