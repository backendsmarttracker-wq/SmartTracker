package com.trackpro.sms.webhook;

import com.trackpro.sms.dto.InboundSmsPayload;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class TermiiWebhookParser {

    @SuppressWarnings("unchecked")
    public InboundSmsPayload parse(Map<String, Object> raw) {
        if(raw==null)throw new com.trackpro.exception.BadRequestException("Invalid SMS callback body");
        Object candidate=raw.containsKey("data")?raw.get("data"):raw;
        if(!(candidate instanceof Map<?,?> data))throw new com.trackpro.exception.BadRequestException("Invalid SMS callback data");

        String from = field(data,"sender",64);
        String to   = field(data,"receiver",64);
        String text = field(data,"text",8192);

        return new InboundSmsPayload(from, to, text, "termii", Instant.now());
    }
    private String field(Map<?,?> data,String name,int maximum){
        Object value=data.get(name);if(value==null)return null;
        if(!(value instanceof String text)||text.length()>maximum)throw new com.trackpro.exception.BadRequestException("Invalid SMS callback field");
        return text;
    }
}
