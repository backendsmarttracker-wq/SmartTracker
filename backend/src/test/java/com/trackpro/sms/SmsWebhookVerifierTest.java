package com.trackpro.sms;

import com.trackpro.config.SmsProperties;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SmsWebhookVerifierTest {
    final String secret=UUID.randomUUID().toString();
    SmsWebhookVerifier configured(){var props=new SmsProperties();props.getWebhook().setSharedSecret(secret);return new SmsWebhookVerifier(props);}
    Map<String,String> headers(){return new HashMap<>(Map.of("X-TrackPro-Sms-Secret",secret,"X-Smarttracker-Webhook-Timestamp",Long.toString(Instant.now().getEpochSecond()),"X-Smarttracker-Webhook-Id","event-"+UUID.randomUUID()));}
    @Test void absentConfigurationAlwaysRejects(){assertFalse(new SmsWebhookVerifier(new SmsProperties()).isValid(Map.of(),Map.of()));}
    @Test void freshAuthenticatedIdentifiedDeliveryPasses(){assertTrue(configured().isValid(headers(),Map.of()));}
    @Test void querySecretsCannotReplaceAuthenticationHeaders(){var values=headers();values.remove("X-TrackPro-Sms-Secret");assertFalse(configured().isValid(values,Map.of("secret",secret)));}
    @Test void invalidMissingAndOversizedAuthenticationRejects(){for(String value:List.of("","invalid","x".repeat(1025))){var values=headers();values.put("X-TrackPro-Sms-Secret",value);assertFalse(configured().isValid(values,Map.of()));}}
    @Test void timestampMustBeFreshAndCannotOverflow(){for(String value:List.of("0",Long.toString(Instant.now().plusSeconds(600).getEpochSecond()),Long.toString(Long.MIN_VALUE),Long.toString(Long.MAX_VALUE))){var values=headers();values.put("X-Smarttracker-Webhook-Timestamp",value);assertFalse(configured().isValid(values,Map.of()));}}
    @Test void missingOrUnboundedEventIdentifiersReject(){var values=headers();values.remove("X-Smarttracker-Webhook-Id");assertFalse(configured().isValid(values,Map.of()));values.put("X-Smarttracker-Webhook-Id","x".repeat(201));assertFalse(configured().isValid(values,Map.of()));}
}
