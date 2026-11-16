package com.trackpro.sms;

import com.trackpro.config.SmsProperties;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class SmsWebhookVerifier {

    private final SmsProperties props;

    public SmsWebhookVerifier(SmsProperties props) {
        this.props = props;
    }

    public boolean isValid(Map<String, String> headers, Map<String, String> params) {
        String expected = props.getWebhook().getSharedSecret();
        if (expected == null || expected.isBlank()) {
            return false;
        }
        String provided = firstPresent(headers, "x-trackpro-sms-secret", "x-sms-webhook-secret");
        if(provided==null||provided.length()>1024)return false;
        if(!java.security.MessageDigest.isEqual(expected.getBytes(java.nio.charset.StandardCharsets.UTF_8),provided.getBytes(java.nio.charset.StandardCharsets.UTF_8)))return false;
        String timestamp=firstPresent(headers,"x-smarttracker-webhook-timestamp");
        String id=eventId(headers);
        if(timestamp==null||!timestamp.matches("[0-9]{1,12}")||id==null||!id.matches("[A-Za-z0-9_.:-]{1,200}"))return false;
        try{long epoch=Long.parseLong(timestamp),now=java.time.Instant.now().getEpochSecond();return epoch>=now-300&&epoch<=now+300;}
        catch(NumberFormatException malformed){return false;}
    }

    public String eventId(Map<String,String> headers){return firstPresent(headers,"x-smarttracker-webhook-id");}

    private String firstPresent(Map<String, String> values, String... keys) {
        if (values == null || values.isEmpty()) return null;
        for (String key : keys) {
            String value = values.get(key);
            if (value != null) return value;
            for (Map.Entry<String, String> entry : values.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(key)) {
                    return entry.getValue();
                }
            }
        }
        return null;
    }
}
