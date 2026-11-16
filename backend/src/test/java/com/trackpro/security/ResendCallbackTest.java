package com.trackpro.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.config.ResendProperties;
import com.trackpro.controller.ResendWebhookController;
import com.trackpro.exception.GlobalExceptionHandler;
import com.trackpro.service.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ResendCallbackTest {
    final CrmEmailService email=mock(CrmEmailService.class);
    final byte[] key=new byte[32];MockMvc mvc;
    @BeforeEach void setup(){
        new java.security.SecureRandom().nextBytes(key);
        var properties=new ResendProperties(true,"","https://api.resend.com","Smart Tracker","","","whsec_"+Base64.getEncoder().encodeToString(key),"","");
        var ds=new DriverManagerDataSource("jdbc:h2:mem:callback_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","");var jdbc=new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE webhook_receipts(provider VARCHAR(32),event_id VARCHAR(200),payload_hash VARCHAR(64),received_at TIMESTAMP,PRIMARY KEY(provider,event_id))");
        var controller=new ResendWebhookController(new ObjectMapper(),new ResendWebhookVerifier(properties),email,new WebhookReceipts(jdbc,new DataSourceTransactionManager(ds)));
        mvc=MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).addFilters(new BoundedRequestFilter()).build();
    }
    String signature(String id,String timestamp,byte[] body)throws Exception{var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));mac.update((id+"."+timestamp+".").getBytes(StandardCharsets.UTF_8));return "v1,"+Base64.getEncoder().encodeToString(mac.doFinal(body));}
    @Test void unicodeSignedDeliveryIsProcessedOnceAndTamperingIsRejected()throws Exception{
        String id="event-"+UUID.randomUUID(),timestamp=Long.toString(Instant.now().getEpochSecond());
        byte[] body="{\"type\":\"email.delivered\",\"data\":{\"email_id\":\"test-message\",\"subject\":\"Lagos café\"}}".getBytes(StandardCharsets.UTF_8);
        String signature=signature(id,timestamp,body);
        for(int repeat=0;repeat<2;repeat++)mvc.perform(post("/api/v1/webhooks/resend").contentType(MediaType.APPLICATION_JSON).content(body).header("svix-id",id).header("svix-timestamp",timestamp).header("svix-signature",signature)).andExpect(status().isOk());
        verify(email,times(1)).updateDelivery("test-message","delivered");
        mvc.perform(post("/api/v1/webhooks/resend").contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"email.failed\"}").header("svix-id",id).header("svix-timestamp",timestamp).header("svix-signature",signature)).andExpect(status().isUnauthorized());
        verifyNoMoreInteractions(email);
    }
    @Test void expiredDeliveryIsRejectedBeforeAnyEffect()throws Exception{
        byte[] body="{}".getBytes(StandardCharsets.UTF_8);String timestamp=Long.toString(Instant.now().minusSeconds(600).getEpochSecond());
        mvc.perform(post("/api/v1/webhooks/resend").contentType(MediaType.APPLICATION_JSON).content(body).header("svix-id","old-event").header("svix-timestamp",timestamp).header("svix-signature",signature("old-event",timestamp,body))).andExpect(status().isUnauthorized());verifyNoInteractions(email);
    }
}
