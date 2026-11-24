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
        // Deliberately no telemetry_events table: claiming and ordering must never read the telemetry history.
        jdbc.execute("CREATE TABLE telemetry_alert_jobs(event_id UUID PRIMARY KEY,device_id UUID NOT NULL,received_at TIMESTAMP NOT NULL,event_time TIMESTAMP NOT NULL,status VARCHAR(16) NOT NULL,attempts INTEGER NOT NULL,next_attempt TIMESTAMP,last_error VARCHAR(100),alarm_only BOOLEAN DEFAULT FALSE NOT NULL)");
        jdbc.execute("CREATE TABLE probe_effects(id UUID PRIMARY KEY)");device.setId(UUID.randomUUID());device.setImei("990000000000001");jdbc.update("INSERT INTO devices(id) VALUES(?)",device.getId());
    }
    UUID pending(Instant at){
        UUID id=UUID.randomUUID();jdbc.update("INSERT INTO telemetry_alert_jobs(event_id,device_id,received_at,status,attempts,next_attempt,last_error,event_time) VALUES(?,?,?,'PENDING',0,?,NULL,?)",id,device.getId(),Timestamp.from(at),Timestamp.from(Instant.now().minusSeconds(1)),Timestamp.from(at));
        var event=new TelemetryEvent();event.setDevice(device);event.setEventTime(at);event.setReceivedAt(at);when(events.findById(id)).thenReturn(Optional.of(event));return id;
    }
    /** Finished (evaluated or skipped) jobs are deleted from the queue. */
    String status(UUID id){var rows=jdbc.queryForList("SELECT status FROM telemetry_alert_jobs WHERE event_id=?",String.class,id);return rows.isEmpty()?"FINISHED":rows.get(0);}
    @Test void partialRuleEffectsRollBackAndTheCommittedRawRecordRemainsRetryable(){
        UUID id=pending(Instant.now().minusSeconds(10));
        doAnswer(call->{jdbc.update("INSERT INTO probe_effects VALUES(?)",UUID.randomUUID());throw new IllegalStateException("fixture transient failure");}).when(rules).evaluateCommitted(any(),eq(device));
        assertTrue(jobs.runOne());assertEquals("RETRY",status(id));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM probe_effects",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT attempts FROM telemetry_alert_jobs WHERE event_id=?",Integer.class,id));
        jdbc.update("UPDATE telemetry_alert_jobs SET next_attempt=? WHERE event_id=?",Timestamp.from(Instant.now().minusSeconds(1)),id);
        doNothing().when(rules).evaluateCommitted(any(),eq(device));assertTrue(jobs.runOne());assertEquals("FINISHED",status(id));assertFalse(jobs.runOne());
    }
    @Test void retryBackoffPreservesPerTrackerOrder(){
        var now=Instant.now();UUID first=pending(now.minusSeconds(20)),second=pending(now.minusSeconds(10));
        jdbc.update("UPDATE telemetry_alert_jobs SET status='RETRY',next_attempt=? WHERE event_id=?",Timestamp.from(now.plusSeconds(300)),first);
        assertFalse(jobs.runOne());assertEquals("PENDING",status(second));
        jdbc.update("UPDATE telemetry_alert_jobs SET next_attempt=? WHERE event_id=?",Timestamp.from(now.minusSeconds(1)),first);
        assertTrue(jobs.runOne());assertEquals("FINISHED",status(first));assertEquals("PENDING",status(second));assertTrue(jobs.runOne());assertEquals("FINISHED",status(second));
        var frames=org.mockito.ArgumentCaptor.forClass(DeviceFrame.class);verify(rules,times(2)).evaluateCommitted(frames.capture(),eq(device));assertTrue(frames.getAllValues().get(0).eventTime().isBefore(frames.getAllValues().get(1).eventTime()));
    }
    @Test void twoWorkersCannotClaimTheSameRawRecord()throws Exception{
        UUID id=pending(Instant.now().minusSeconds(10));var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var executor=Executors.newSingleThreadExecutor();
        doAnswer(call->{entered.countDown();if(!release.await(5,TimeUnit.SECONDS))throw new IllegalStateException("Fixture timed out");return null;}).when(rules).evaluateCommitted(any(),eq(device));
        try{var first=executor.submit(jobs::runOne);assertTrue(entered.await(5,TimeUnit.SECONDS));assertFalse(jobs.runOne());release.countDown();assertTrue(first.get(5,TimeUnit.SECONDS));assertEquals("FINISHED",status(id));verify(rules,times(1)).evaluateCommitted(any(),eq(device));}
        finally{release.countDown();executor.shutdownNow();}
    }
    @Test void anAccountTransferCannotGenerateAnOldEventInTheNewAccount(){
        UUID id=pending(Instant.now().minusSeconds(10));var account=new OrganisationEntity();account.setId(UUID.randomUUID());device.setOrganisation(account);
        assertTrue(jobs.runOne());assertEquals("FINISHED",status(id));verifyNoInteractions(rules);
    }
    @Test void preTransferJobIsSkippedBeforeTryingToReadTheNowHiddenOrmRow(){
        UUID id=pending(Instant.now().minusSeconds(10));
        jdbc.update("UPDATE devices SET data_visible_from=? WHERE id=?",Timestamp.from(Instant.now()),device.getId());
        clearInvocations(events);assertTrue(jobs.runOne());assertEquals("FINISHED",status(id));
        verifyNoInteractions(events,rules);
    }
    void ready(UUID id){jdbc.update("UPDATE telemetry_alert_jobs SET next_attempt=? WHERE event_id=?",Timestamp.from(Instant.now().minusSeconds(1)),id);}
    @Test void aPoisonJobBecomesDeadAfterBoundedAttemptsAndThenStopsBlockingTheTracker(){
        var now=Instant.now();UUID poison=pending(now.minusSeconds(20)),later=pending(now.minusSeconds(10));
        var poisonTime=events.findById(poison).orElseThrow().getEventTime();
        doAnswer(call->{if(((DeviceFrame)call.getArgument(0)).eventTime().equals(poisonTime))throw new IllegalStateException("fixture poison");return null;}).when(rules).evaluateCommitted(any(),eq(device));
        long previousDelay=0;
        for(int attempt=1;attempt<TelemetryAlertJobs.MAX_ATTEMPTS;attempt++){
            assertTrue(jobs.runOne());assertEquals("RETRY",status(poison));assertEquals("PENDING",status(later),"order is preserved while the job can still succeed");
            long delay=jdbc.queryForObject("SELECT next_attempt FROM telemetry_alert_jobs WHERE event_id=?",Timestamp.class,poison).toInstant().getEpochSecond()-Instant.now().getEpochSecond();
            assertTrue(delay>=previousDelay,"backoff must not shrink");previousDelay=delay;ready(poison);
        }
        assertTrue(jobs.runOne());assertEquals("DEAD",status(poison));
        assertEquals(TelemetryAlertJobs.MAX_ATTEMPTS,jdbc.queryForObject("SELECT attempts FROM telemetry_alert_jobs WHERE event_id=?",Integer.class,poison));
        var backlog=jobs.backlog();assertEquals(1,backlog.pending());assertEquals(1,backlog.dead());assertTrue(backlog.oldestPendingAge().getSeconds()>=9);
        assertTrue(jobs.runOne());assertEquals("FINISHED",status(later),"a dead job no longer blocks later alerts for the tracker");
        assertFalse(jobs.runOne());assertEquals(0,jobs.backlog().pending());
    }
    @Test void oneBatchClaimTakesTheHeadJobOfEveryTrackerOnly(){
        var other=new DeviceEntity();other.setId(UUID.randomUUID());other.setImei("990000000000002");jdbc.update("INSERT INTO devices(id) VALUES(?)",other.getId());
        var now=Instant.now();UUID a1=pending(now.minusSeconds(30)),a2=pending(now.minusSeconds(20));
        UUID b1=UUID.randomUUID();jdbc.update("INSERT INTO telemetry_alert_jobs(event_id,device_id,received_at,status,attempts,next_attempt,last_error,event_time) VALUES(?,?,?,'PENDING',0,?,NULL,?)",b1,other.getId(),Timestamp.from(now.minusSeconds(25)),Timestamp.from(now.minusSeconds(1)),Timestamp.from(now.minusSeconds(25)));
        var event=new TelemetryEvent();event.setDevice(other);event.setEventTime(now.minusSeconds(25));when(events.findById(b1)).thenReturn(Optional.of(event));
        assertEquals(2,jobs.runBatch(50));assertEquals("FINISHED",status(a1));assertEquals("FINISHED",status(b1));assertEquals("PENDING",status(a2));
        jobs.drain();assertEquals("FINISHED",status(a2));
    }
    @Test void aLeaseThatExpiresAfterTheFinalAttemptBecomesDead(){
        UUID id=pending(Instant.now().minusSeconds(10));
        jdbc.update("UPDATE telemetry_alert_jobs SET attempts=?,next_attempt=? WHERE event_id=?",TelemetryAlertJobs.MAX_ATTEMPTS,Timestamp.from(Instant.now().minusSeconds(1)),id);
        assertFalse(jobs.runOne());assertEquals(1,jobs.expireExhausted());assertEquals("DEAD",status(id));verifyNoInteractions(rules);
    }
    @Test void aLeasedJobIsNotClaimedAgainUntilTheLeaseExpires(){
        UUID id=pending(Instant.now().minusSeconds(10));
        jdbc.update("UPDATE telemetry_alert_jobs SET attempts=1,next_attempt=? WHERE event_id=?",Timestamp.from(Instant.now().plusSeconds(60)),id);
        assertFalse(jobs.runOne());verifyNoInteractions(rules);ready(id);assertTrue(jobs.runOne());assertEquals("FINISHED",status(id));verify(rules,times(1)).evaluateCommitted(any(),eq(device));
    }
    @Test void claimCostDoesNotDependOnTelemetryHistoryOrFinishedWork(){
        // Finished work leaves the queue, so the rows a claim can touch are bounded by open jobs, not history.
        var now=Instant.now();var finished=new ArrayList<UUID>();
        for(int i=0;i<200;i++)finished.add(pending(now.minusSeconds(400-i)));
        for(int i=0;i<10;i++)jobs.drain();
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM telemetry_alert_jobs",Integer.class));
        assertEquals(0,jobs.backlog().pending());
        UUID fresh=pending(now.minusSeconds(1));assertTrue(jobs.runOne());assertEquals("FINISHED",status(fresh));
        assertThrows(org.springframework.jdbc.BadSqlGrammarException.class,()->jdbc.queryForObject("SELECT count(*) FROM telemetry_events",Integer.class),"the fixture has no history table, so no claim path can read it");
    }
}
