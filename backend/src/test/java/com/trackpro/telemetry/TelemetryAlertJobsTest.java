package com.trackpro.telemetry;
import com.trackpro.alert.service.AlertRuleEvaluator;
import com.trackpro.model.*;
import com.trackpro.repository.TelemetryEventRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TelemetryAlertJobsTest {
    final DriverManagerDataSource ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000","sa","");
    final JdbcTemplate jdbc=new JdbcTemplate(ds);final TelemetryEventRepository events=mock(TelemetryEventRepository.class);final AlertRuleEvaluator rules=mock(AlertRuleEvaluator.class);
    final TelemetryAlertJobs jobs=new TelemetryAlertJobs(new NamedParameterJdbcTemplate(jdbc),events,rules,new DataSourceTransactionManager(ds));
    final DeviceEntity device=new DeviceEntity();
    TelemetryAlertJobsTest(){
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,data_visible_from TIMESTAMP)");
        jdbc.execute("CREATE TABLE telemetry_events(id UUID PRIMARY KEY,device_id UUID,received_at TIMESTAMP,alert_status VARCHAR(16),alert_attempts INTEGER,alert_next_attempt TIMESTAMP,alert_error VARCHAR(100),event_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE probe_effects(id UUID PRIMARY KEY)");device.setId(UUID.randomUUID());device.setImei("990000000000001");jdbc.update("INSERT INTO devices(id) VALUES(?)",device.getId());
    }
    UUID pending(Instant at){
        UUID id=UUID.randomUUID();jdbc.update("INSERT INTO telemetry_events(id,device_id,received_at,alert_status,alert_attempts,alert_next_attempt,alert_error,event_time) VALUES(?,?,?,'PENDING',0,?,NULL,?)",id,device.getId(),Timestamp.from(at),Timestamp.from(Instant.now().minusSeconds(1)),Timestamp.from(at));
        var event=new TelemetryEvent();event.setDevice(device);event.setEventTime(at);event.setReceivedAt(at);when(events.findById(id)).thenReturn(Optional.of(event));return id;
    }
    String status(UUID id){return jdbc.queryForObject("SELECT alert_status FROM telemetry_events WHERE id=?",String.class,id);}
    @Test void partialRuleEffectsRollBackAndTheCommittedRawRecordRemainsRetryable(){
        UUID id=pending(Instant.now().minusSeconds(10));
        doAnswer(call->{jdbc.update("INSERT INTO probe_effects VALUES(?)",UUID.randomUUID());throw new IllegalStateException("fixture transient failure");}).when(rules).evaluateCommitted(any(),eq(device));
        assertTrue(jobs.runOne());assertEquals("RETRY",status(id));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM probe_effects",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT alert_attempts FROM telemetry_events WHERE id=?",Integer.class,id));
        jdbc.update("UPDATE telemetry_events SET alert_next_attempt=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(1)),id);
        doNothing().when(rules).evaluateCommitted(any(),eq(device));assertTrue(jobs.runOne());assertEquals("DONE",status(id));assertFalse(jobs.runOne());
    }
    @Test void retryBackoffPreservesPerTrackerOrder(){
        var now=Instant.now();UUID first=pending(now.minusSeconds(20)),second=pending(now.minusSeconds(10));
        jdbc.update("UPDATE telemetry_events SET alert_status='RETRY',alert_next_attempt=? WHERE id=?",Timestamp.from(now.plusSeconds(300)),first);
        assertFalse(jobs.runOne());assertEquals("PENDING",status(second));
        jdbc.update("UPDATE telemetry_events SET alert_next_attempt=? WHERE id=?",Timestamp.from(now.minusSeconds(1)),first);
        assertTrue(jobs.runOne());assertEquals("DONE",status(first));assertEquals("PENDING",status(second));assertTrue(jobs.runOne());assertEquals("DONE",status(second));
        var frames=org.mockito.ArgumentCaptor.forClass(DeviceFrame.class);verify(rules,times(2)).evaluateCommitted(frames.capture(),eq(device));assertTrue(frames.getAllValues().get(0).eventTime().isBefore(frames.getAllValues().get(1).eventTime()));
    }
    @Test void twoWorkersCannotClaimTheSameRawRecord()throws Exception{
        UUID id=pending(Instant.now().minusSeconds(10));var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var executor=Executors.newSingleThreadExecutor();
        doAnswer(call->{entered.countDown();if(!release.await(5,TimeUnit.SECONDS))throw new IllegalStateException("Fixture timed out");return null;}).when(rules).evaluateCommitted(any(),eq(device));
        try{var first=executor.submit(jobs::runOne);assertTrue(entered.await(5,TimeUnit.SECONDS));assertFalse(jobs.runOne());release.countDown();assertTrue(first.get(5,TimeUnit.SECONDS));assertEquals("DONE",status(id));verify(rules,times(1)).evaluateCommitted(any(),eq(device));}
        finally{release.countDown();executor.shutdownNow();}
    }
    @Test void anAccountTransferCannotGenerateAnOldEventInTheNewAccount(){
        UUID id=pending(Instant.now().minusSeconds(10));var account=new OrganisationEntity();account.setId(UUID.randomUUID());device.setOrganisation(account);
        assertTrue(jobs.runOne());assertEquals("SKIPPED",status(id));verifyNoInteractions(rules);
    }
    @Test void preTransferJobIsSkippedBeforeTryingToReadTheNowHiddenOrmRow(){
        UUID id=pending(Instant.now().minusSeconds(10));
        jdbc.update("UPDATE devices SET data_visible_from=? WHERE id=?",Timestamp.from(Instant.now()),device.getId());
        clearInvocations(events);assertTrue(jobs.runOne());assertEquals("SKIPPED",status(id));
        verifyNoInteractions(events,rules);
    }
}
