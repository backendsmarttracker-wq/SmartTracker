package com.trackpro.service;

import com.trackpro.config.ResendProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

@Component
public class ResendWebhookVerifier {
    private final ResendProperties properties;

    public ResendWebhookVerifier(ResendProperties properties) { this.properties = properties; }

    public boolean valid(String id, String timestamp, String signature, String payload) {
        return payload!=null&&valid(id,timestamp,signature,payload.getBytes(StandardCharsets.UTF_8));
    }

    public boolean valid(String id, String timestamp, String signature, byte[] payload) {
        try {
            if (id == null || !id.matches("[A-Za-z0-9_.:-]{1,200}") || timestamp == null || !timestamp.matches("[0-9]{1,12}") || signature == null || signature.length()>4096 || payload == null || payload.length>65536) return false;
            long epoch = Long.parseLong(timestamp);
            long now=Instant.now().getEpochSecond();if(epoch<now-300||epoch>now+300)return false;
            String secret = properties.webhookSecret();
            if (secret == null || secret.isBlank()) return false;
            if (secret.startsWith("whsec_")) secret = secret.substring(6);
            byte[] key = Base64.getDecoder().decode(secret);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update((id + "." + timestamp + ".").getBytes(StandardCharsets.UTF_8));
            byte[] expected = mac.doFinal(payload);
            for (String item : signature.split("\\s+")) {
                if(!item.startsWith("v1,"))continue;
                String encoded = item.substring(3);
                try {
                    if (MessageDigest.isEqual(expected, Base64.getDecoder().decode(encoded))) return true;
                } catch (IllegalArgumentException ignored) { }
            }
            return false;
        } catch (Exception ignored) {
            return false;
        }
    }
}
