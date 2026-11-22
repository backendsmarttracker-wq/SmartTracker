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
    public String sendAlert(String to,String subject,String html,String text,String idempotencyKey){return send(to,List.of(),List.of(),List.of(),subject,html,text,idempotencyKey);}
    private String send(String to,List<String> cc,List<String> bcc,List<Attachment> attachments,String subject,String html,String text,String idempotencyKey){
        requireEnabled();
        try {
            return post(payload(properties,new Message(List.of(to),cc,bcc,subject,html,text,attachments)),idempotencyKey);
        } catch (RestClientResponseException exception) {
            throw new BadRequestException("Email provider rejected the request (HTTP " + exception.getStatusCode().value()+")");
        }
    }

    /** One message to several visible (To, Cc) and hidden (Bcc) recipients. */
    public record Message(List<String> to,List<String> cc,List<String> bcc,String subject,String html,String text,List<Attachment> attachments) {
        public Message{to=to==null?List.of():List.copyOf(to);cc=cc==null?List.of():List.copyOf(cc);bcc=bcc==null?List.of():List.copyOf(bcc);attachments=attachments==null?List.of():List.copyOf(attachments);}
    }
    /** A provider failure with enough detail to decide whether the same request may be retried. */
    public static class ProviderException extends RuntimeException {
        private final boolean retryable;private final Integer status;
        public ProviderException(String message,boolean retryable,Integer status,Throwable cause){super(message,cause);this.retryable=retryable;this.status=status;}
        public boolean retryable(){return retryable;}
        public Integer status(){return status;}
    }

    /** Builds the provider request body: to, cc and bcc are arrays; empty optional lists are omitted. */
    public static Map<String,Object> payload(ResendProperties properties,Message message){
        if(message.to().isEmpty())throw new IllegalArgumentException("An email needs at least one To recipient");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", properties.fromName() + " <" + properties.fromEmail() + ">");
        body.put("to", message.to());
        if (!message.cc().isEmpty()) body.put("cc", message.cc());
        if (!message.bcc().isEmpty()) body.put("bcc", message.bcc());
        if (!message.attachments().isEmpty()) {
            body.put("attachments", message.attachments().stream().map(attachment -> Map.of(
                    "filename", attachment.filename(),
                    "content_type", attachment.contentType(),
                    "content", attachment.content()
            )).toList());
        }
        if (properties.replyTo() != null && !properties.replyTo().isBlank()) body.put("reply_to", properties.replyTo());
        body.put("subject", message.subject());
        body.put("html", message.html());
        body.put("text", message.text());
        return body;
    }

    /**
     * Sends one message. Rate limiting, provider errors (5xx) and network failures are retryable; other rejections
     * (invalid address, unverified sender, oversize message) are not. The idempotency key makes a retry after an
     * unknown outcome safe: the provider returns the original result instead of sending twice.
     */
    public String sendMessage(Message message,String idempotencyKey){
        if(!configured())throw new ProviderException("Email delivery is not configured",false,null,null);
        try{return post(payload(properties,message),idempotencyKey);}
        catch(RestClientResponseException rejected){int status=rejected.getStatusCode().value();throw new ProviderException("Email provider rejected the message (HTTP "+status+")",status==429||status>=500,status,rejected);}
        catch(org.springframework.web.client.ResourceAccessException unreachable){throw new ProviderException("Email provider could not be reached",true,null,unreachable);}
        catch(BadRequestException missingId){throw new ProviderException(missingId.getMessage(),true,null,missingId);}
    }

    public boolean configured(){return properties.enabled()&&properties.apiKey()!=null&&!properties.apiKey().isBlank();}

    private String post(Map<String,Object> body,String idempotencyKey){
        JsonNode response = parse(client.post().uri("/emails")
                .headers(headers->{if(idempotencyKey!=null)headers.set("Idempotency-Key",idempotencyKey);})
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve().body(String.class));
        String id = response == null ? null : response.path("id").asText(null);
        if (id == null || id.isBlank()) throw new BadRequestException("Resend did not return an email ID");
        return id;
    }

    public JsonNode receivedEmail(String emailId) {
        requireEnabled();
        return parse(client.get().uri("/emails/receiving/{id}", emailId).retrieve().body(String.class));
    }

    /** Responses are read as text: the client's message converters use a different JSON library than JsonNode. */
    private static JsonNode parse(String body){
        if(body==null||body.isBlank())return null;
        try{return JSON.readTree(body);}catch(com.fasterxml.jackson.core.JsonProcessingException malformed){throw new BadRequestException("Email provider returned an unreadable response");}
    }
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON=new com.fasterxml.jackson.databind.ObjectMapper();

    public ResendProperties properties() { return properties; }

    private void requireEnabled() {
        if (!properties.enabled() || properties.apiKey() == null || properties.apiKey().isBlank()) {
            throw new BadRequestException("CRM email is not configured");
        }
    }
}
