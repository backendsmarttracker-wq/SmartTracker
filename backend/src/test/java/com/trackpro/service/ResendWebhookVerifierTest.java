package com.trackpro.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.trackpro.config.ResendProperties;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class ResendWebhookVerifierTest {
    @Test
    void verifiesValidSvixSignature() throws Exception {
        String encodedSecret = Base64.getEncoder().encodeToString("crm-webhook-secret".getBytes(StandardCharsets.UTF_8));
        ResendProperties properties = new ResendProperties(true, "key", "https://api.resend.com",
                "Smart Tracker", "support@smarttracker.cloud", "support@smarttracker.cloud",
                "whsec_" + encodedSecret, "https://smarttracker.cloud/logo.png", "https://smarttracker.cloud");
        ResendWebhookVerifier verifier = new ResendWebhookVerifier(properties);
        String id = "msg_test";
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        String payload = "{\"type\":\"email.received\"}";
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(encodedSecret), "HmacSHA256"));
        String signature = Base64.getEncoder().encodeToString(
                mac.doFinal((id + "." + timestamp + "." + payload).getBytes(StandardCharsets.UTF_8)));

        assertThat(verifier.valid(id, timestamp, "v1," + signature, payload)).isTrue();
        assertThat(verifier.valid(id, timestamp, "v1,invalid", payload)).isFalse();
    }
}
