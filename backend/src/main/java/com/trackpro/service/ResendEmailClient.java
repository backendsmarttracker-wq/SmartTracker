package com.trackpro.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.config.ResendProperties;
import com.trackpro.exception.BadRequestException;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

@Component
public class ResendEmailClient {
    public record Attachment(String filename, String contentType, String content) { }
    private final ResendProperties properties;
    private final RestClient client;

    public ResendEmailClient(ResendProperties properties) {
        this.properties = properties;
        var requests=new org.springframework.http.client.JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build());requests.setReadTimeout(java.time.Duration.ofSeconds(30));
        this.client = RestClient.builder()
                .requestFactory(requests)
                .baseUrl(properties.apiUrl())
                .defaultHeader("Authorization", "Bearer " + (properties.apiKey() == null ? "" : properties.apiKey()))
                .build();
    }

    public String send(String to, List<String> cc, List<String> bcc, List<Attachment> attachments,
                       String subject, String html, String text) {
        return send(to,cc,bcc,attachments,subject,html,text,null);
    }
    public String sendScheduledReport(String to,Attachment attachment,String subject,String html,String text,String idempotencyKey){return send(to,List.of(),List.of(),List.of(attachment),subject,html,text,idempotencyKey);}
    public String sendAlert(String to,String subject,String html,String text,String idempotencyKey){return send(to,List.of(),List.of(),List.of(),subject,html,text,idempotencyKey);}
    private String send(String to,List<String> cc,List<String> bcc,List<Attachment> attachments,String subject,String html,String text,String idempotencyKey){
        requireEnabled();
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("from", properties.fromName() + " <" + properties.fromEmail() + ">");
            body.put("to", List.of(to));
            if (cc != null && !cc.isEmpty()) body.put("cc", cc);
            if (bcc != null && !bcc.isEmpty()) body.put("bcc", bcc);
            if (attachments != null && !attachments.isEmpty()) {
                body.put("attachments", attachments.stream().map(attachment -> Map.of(
                        "filename", attachment.filename(),
                        "content_type", attachment.contentType(),
                        "content", attachment.content()
                )).toList());
            }
            body.put("reply_to", properties.replyTo());
            body.put("subject", subject);
            body.put("html", html);
            body.put("text", text);
            JsonNode response = client.post().uri("/emails")
                    .headers(headers->{if(idempotencyKey!=null)headers.set("Idempotency-Key",idempotencyKey);})
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve().body(JsonNode.class);
            String id = response == null ? null : response.path("id").asText(null);
            if (id == null || id.isBlank()) throw new BadRequestException("Resend did not return an email ID");
            return id;
        } catch (RestClientResponseException exception) {
            throw new BadRequestException("Email provider rejected the request (HTTP " + exception.getStatusCode().value()+")");
        }
    }

    public JsonNode receivedEmail(String emailId) {
        requireEnabled();
        return client.get().uri("/emails/receiving/{id}", emailId).retrieve().body(JsonNode.class);
    }

    public ResendProperties properties() { return properties; }

    private void requireEnabled() {
        if (!properties.enabled() || properties.apiKey() == null || properties.apiKey().isBlank()) {
            throw new BadRequestException("CRM email is not configured");
        }
    }
}
