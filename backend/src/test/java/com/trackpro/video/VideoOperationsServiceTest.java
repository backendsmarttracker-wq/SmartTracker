package com.trackpro.video;

import com.trackpro.security.*;
import com.trackpro.service.ResendEmailClient;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VideoOperationsServiceTest {
    RecordingResourceStoreTest db;ResendEmailClient email;VideoOperationsService operations;Instant now;
    @BeforeEach void setup()throws Exception{
        db=new RecordingResourceStoreTest();db.setup();try(var input=new org.springframework.core.io.ClassPathResource("db/migration/V95__video_operations.sql").getInputStream()){for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank())db.jdbc.execute(sql);}
        email=mock(ResendEmailClient.class);operations=service("ops@example.test");now=Instant.now();
    }
    VideoOperationsService service(String recipients){return new VideoOperationsService(db.jdbc,email,new DataSourceTransactionManager(db.source),recipients);}
    @AfterEach void close(){db.close();}
    int notices(){return db.jdbc.queryForObject("SELECT count(*) FROM video_health_deliveries",Integer.class);}
    @Test void onlyTwoConsecutiveFailuresOfTheSameCheckQueueOneIncidentNotice(){
        operations.record("storage",false,"UNAVAILABLE",now);operations.record("redis",false,"NO_PONG",now.plusSeconds(31));assertEquals(0,notices());
        operations.record("storage",false,"UNAVAILABLE",now.plusSeconds(61));assertEquals(1,notices());operations.record("storage",false,"UNAVAILABLE",now.plusSeconds(122));assertEquals(1,notices());
        operations.record("storage",true,"AVAILABLE",now.plusSeconds(183));assertEquals("SKIPPED",db.jdbc.queryForObject("SELECT status FROM video_health_deliveries",String.class));assertEquals(0,db.jdbc.queryForObject("SELECT consecutive_failures FROM video_health_checks WHERE check_key='storage'",Integer.class));
        operations.record("storage",false,"UNAVAILABLE",now.plusSeconds(244));assertEquals(1,notices());operations.record("storage",false,"UNAVAILABLE",now.plusSeconds(305));assertEquals(2,notices());
    }
    @Test void duplicateWorkerObservationsDoNotArtificiallyBecomeConsecutiveFailures(){operations.record("storage",false,"UNAVAILABLE",now);service("ops@example.test").record("storage",false,"UNAVAILABLE",now.plusSeconds(1));assertEquals(0,notices());assertEquals(1,db.jdbc.queryForObject("SELECT consecutive_failures FROM video_health_checks",Integer.class));}
    @Test void cameraSpecificRecoveryReviewIsVisibleWithoutOperationsEmails(){operations.record("evidence_recovery",false,"Ownership review required",now,false);operations.record("evidence_recovery",false,"Ownership review required",now.plusSeconds(61),false);assertEquals(0,notices());assertEquals(2,db.jdbc.queryForObject("SELECT consecutive_failures FROM video_health_checks",Integer.class));assertFalse(db.jdbc.queryForObject("SELECT email_eligible FROM video_health_checks",Boolean.class));}
    @Test void emailRetriesKeepOneIdempotencyIdentityAndNeverPersistProviderSecrets(){
        operations.record("storage",false,"UNAVAILABLE",now);operations.record("storage",false,"UNAVAILABLE",now.plusSeconds(61));when(email.sendAlert(anyString(),anyString(),anyString(),anyString(),anyString())).thenThrow(new IllegalStateException("provider-private-key-value")).thenReturn("provider-id");
        assertTrue(operations.deliverOne(now.plusSeconds(62)));assertEquals("RETRY",db.jdbc.queryForObject("SELECT status FROM video_health_deliveries",String.class));assertFalse(db.jdbc.queryForObject("SELECT last_error FROM video_health_deliveries",String.class).contains("private"));
        assertTrue(operations.deliverOne(now.plusSeconds(200)));assertEquals("ACCEPTED",db.jdbc.queryForObject("SELECT status FROM video_health_deliveries",String.class));var keys=org.mockito.ArgumentCaptor.forClass(String.class);verify(email,times(2)).sendAlert(eq("ops@example.test"),anyString(),anyString(),anyString(),keys.capture());assertEquals(keys.getAllValues().get(0),keys.getAllValues().get(1));assertEquals(1,notices());
    }
    @Test void expiredLeasesCanBeRecoveredByAnotherWorkerButNotBeforeTheirDeadline(){operations.record("storage",false,"UNAVAILABLE",now);operations.record("storage",false,"UNAVAILABLE",now.plusSeconds(61));var first=operations.claim(now.plusSeconds(62));assertNotNull(first);assertNull(service("ops@example.test").claim(now.plusSeconds(63)));var replacement=service("ops@example.test").claim(now.plusSeconds(183));assertEquals(first.id(),replacement.id());assertNotEquals(first.lease(),replacement.lease());assertEquals(2,replacement.attempt());}
    @Test void recoveryBeforeDeliveryCancelsTheQueuedNoticeAndNoRecipientsMeansNoEmail(){operations.record("storage",false,"UNAVAILABLE",now);operations.record("storage",false,"UNAVAILABLE",now.plusSeconds(61));operations.record("storage",true,"AVAILABLE",now.plusSeconds(122));assertFalse(operations.deliverOne(now.plusSeconds(123)));verifyNoInteractions(email);var silent=service("");silent.record("redis",false,"NO_PONG",now);silent.record("redis",false,"NO_PONG",now.plusSeconds(61));assertEquals(1,notices());}
    @Test void platformStorageSummaryRequiresRootAndDoesNotExposeRecipientsOrSecrets(){assertThrows(org.springframework.security.access.AccessDeniedException.class,()->operations.overview());var principal=new TrackProUserPrincipal(db.actor,"admin@example.test","",true,List.of("SUPER_ADMIN"));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,null,List.of()));var summary=operations.overview();assertEquals(true,summary.get("emailRecipientsConfigured"));assertFalse(summary.toString().contains("ops@example.test"));assertTrue(summary.containsKey("storage"));assertTrue(summary.containsKey("recoveryIssues"));}
}
