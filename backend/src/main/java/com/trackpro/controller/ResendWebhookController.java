package com.trackpro.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.UnauthorizedException;
import com.trackpro.service.CrmEmailService;
import com.trackpro.service.ResendWebhookVerifier;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/webhooks/resend")
public class ResendWebhookController {
    private final ObjectMapper objectMapper;
    private final ResendWebhookVerifier verifier;
    private final CrmEmailService service;
    private final com.trackpro.security.WebhookReceipts receipts;
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.alert.service.AlertEmailOutbox alerts;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.reporting.ReportScheduleService reportSchedules;

    public ResendWebhookController(ObjectMapper objectMapper, ResendWebhookVerifier verifier, CrmEmailService service,com.trackpro.security.WebhookReceipts receipts) {
        this.objectMapper = objectMapper;
        this.verifier = verifier;
        this.service = service;
        this.receipts = receipts;
    }

    private static java.util.List<String> recipients(JsonNode data){var result=new java.util.ArrayList<String>();var to=data.path("to");if(to.isArray())to.forEach(value->result.add(value.asText()));else if(to.isTextual())result.add(to.asText());return result;}

    @PostMapping
    public Map<String, Boolean> receive(@RequestBody byte[] payload,
            @RequestHeader("svix-id") String id,
            @RequestHeader("svix-timestamp") String timestamp,
            @RequestHeader("svix-signature") String signature) throws Exception {
        if (!verifier.valid(id, timestamp, signature, payload)) throw new UnauthorizedException("Invalid Resend webhook signature");
        JsonNode event;
        try{event=objectMapper.readTree(payload);}catch(com.fasterxml.jackson.core.JsonProcessingException malformed){throw new com.trackpro.exception.BadRequestException("Invalid webhook body");}
        if(event==null||!event.isObject())throw new com.trackpro.exception.BadRequestException("Invalid webhook body");
        String type = event.path("type").asText();
        JsonNode data = event.path("data");
        String emailId = data.path("email_id").asText(null);
        return receipts.once("resend",id,com.trackpro.security.TokenHasher.sha256Hex(new String(payload,java.nio.charset.StandardCharsets.UTF_8)),()->{
            if ("email.received".equals(type)) service.receive(emailId, data);
            else if (type.startsWith("email.")) {service.updateDelivery(emailId, type.substring(6));if(alerts!=null)alerts.providerEvent(emailId,type.substring(6));if(reportSchedules!=null)reportSchedules.providerEvent(emailId,type.substring(6),recipients(data));}
            return Map.of("received",true);
        },()->Map.of("received",true,"duplicate",true));
    }
}
