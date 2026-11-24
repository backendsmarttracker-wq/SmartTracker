package com.trackpro.telemetry;
import com.trackpro.alert.service.AlertRuleEvaluator;
import com.trackpro.repository.TelemetryEventRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Raw data and pending work commit together; each ordered rule evaluation commits atomically.
 *
 * <p>Work lives in the small telemetry_alert_jobs queue (V54), never in the telemetry history: claims and the
 * per-tracker ordering check read only open jobs through partial indexes, and a finished job is deleted.
 * One short transaction claims the head job of up to a batch of trackers with FOR UPDATE SKIP LOCKED (PostgreSQL and
 * H2), counts the attempt and leases them by moving next_attempt forward. Each job is then evaluated in its own
 * transaction. A worker that dies mid-job leaves the lease to expire and the job is claimed again. Jobs stay
 * PENDING/RETRY while leased, so later jobs of the same tracker remain ordered behind them.
 *
 * <p>Failures back off exponentially; after {@link #MAX_ATTEMPTS} attempts a job becomes DEAD, which is terminal
 * and no longer blocks later jobs for that tracker.
 */
@Service
public class TelemetryAlertJobs {
    public static final int MAX_ATTEMPTS=8;
    static final int BATCH=50;
    static final Duration LEASE=Duration.ofSeconds(60);
    static final Duration DRAIN_BUDGET=Duration.ofSeconds(5);
    private static final Logger log=LoggerFactory.getLogger(TelemetryAlertJobs.class);
    private final NamedParameterJdbcTemplate jdbc;private final TelemetryEventRepository events;private final AlertRuleEvaluator rules;private final TransactionTemplate tx;
    public TelemetryAlertJobs(NamedParameterJdbcTemplate jdbc,TelemetryEventRepository events,AlertRuleEvaluator rules,PlatformTransactionManager manager){
        this.jdbc=jdbc;this.events=events;this.rules=rules;tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);tx.setTimeout(20);
    }
    private record Candidate(UUID id,int attempts,UUID device,Instant eventTime,boolean alarmOnly){}
    /** Read model for later metrics: ready-or-leased work, terminal failures and the age of the oldest open job. */
    public record Backlog(long pending,long dead,Duration oldestPendingAge){}

    @Scheduled(initialDelayString="${trackpro.telemetry.alert-jobs.initial-delay-ms:5000}",fixedDelayString="${trackpro.telemetry.alert-jobs.interval-ms:1000}")
    public void drain(){
        expireExhausted();
        // Each round takes the head job of up to BATCH trackers; keep going while work remains, within a time budget.
        long deadline=System.nanoTime()+DRAIN_BUDGET.toNanos();
        for(int round=0;round<200&&System.nanoTime()<deadline;round++)if(runBatch(BATCH)==0)break;
    }
    /** Processes at most one job; true when a job was claimed (whether it succeeded or failed). */
    public boolean runOne(){return runBatch(1)>0;}

    /** Claims up to {@code limit} jobs (at most one per tracker, the oldest open one) and evaluates each. */
    public int runBatch(int limit){
        var claimed=claim(limit);
        for(var job:claimed)process(job);
        return claimed.size();
    }

    public Backlog backlog(){
        Instant now=Instant.now();
        long pending=Optional.ofNullable(jdbc.queryForObject("SELECT count(*) FROM telemetry_alert_jobs WHERE status IN ('PENDING','RETRY')",Map.of(),Long.class)).orElse(0L);
        long dead=Optional.ofNullable(jdbc.queryForObject("SELECT count(*) FROM telemetry_alert_jobs WHERE status='DEAD'",Map.of(),Long.class)).orElse(0L);
        Timestamp oldest=jdbc.queryForObject("SELECT min(received_at) FROM telemetry_alert_jobs WHERE status IN ('PENDING','RETRY')",Map.of(),Timestamp.class);
        Duration age=oldest==null?Duration.ZERO:Duration.between(oldest.toInstant(),now);
        return new Backlog(pending,dead,age.isNegative()?Duration.ZERO:age);
    }

    private List<Candidate> claim(int limit){
        Instant now=Instant.now();
        List<Candidate> rows=tx.execute(status->{
            var ready=jdbc.query("""
                SELECT j.event_id,j.attempts,j.device_id,j.event_time,j.alarm_only FROM telemetry_alert_jobs j
                WHERE j.status IN ('PENDING','RETRY') AND j.next_attempt<=:now AND j.attempts<:max
                AND NOT EXISTS(SELECT 1 FROM telemetry_alert_jobs prior WHERE prior.device_id=j.device_id AND prior.status IN ('PENDING','RETRY')
                    AND (prior.received_at<j.received_at OR (prior.received_at=j.received_at AND prior.event_id<j.event_id)))
                ORDER BY j.received_at,j.event_id LIMIT :limit FOR UPDATE SKIP LOCKED
                """,Map.of("now",Timestamp.from(now),"max",MAX_ATTEMPTS,"limit",limit),
                (r,n)->new Candidate(r.getObject("event_id",UUID.class),r.getInt("attempts")+1,r.getObject("device_id",UUID.class),r.getTimestamp("event_time").toInstant(),r.getBoolean("alarm_only")));
            if(!ready.isEmpty())jdbc.update("UPDATE telemetry_alert_jobs SET attempts=attempts+1,next_attempt=:lease WHERE event_id IN (:ids)",
                Map.of("lease",Timestamp.from(now.plus(LEASE)),"ids",ready.stream().map(Candidate::id).toList()));
            return ready;
        });
        return rows==null?List.of():rows;
    }

    private void process(Candidate job){
        try{tx.executeWithoutResult(status->{
            var boundaries=jdbc.query("SELECT data_visible_from FROM devices WHERE id=:id FOR UPDATE",Map.of("id",job.device()),(r,n)->r.getTimestamp(1));
            if(boundaries.isEmpty()||boundaries.get(0)!=null&&job.eventTime().isBefore(boundaries.get(0).toInstant())){finish(job);return;}
            var event=events.findById(job.id()).orElseThrow();var device=event.getDevice();
            if(!Objects.equals(event.getIngestAccountId(),device.getOrganisation()==null?null:device.getOrganisation().getId())){finish(job);return;}
            var frame=DeviceFrame.builder().imei(device.getImei()).eventTime(event.getEventTime()).latitude(event.getLatitude()).longitude(event.getLongitude())
                .altitudeM(event.getAltitudeM()).speedKph(event.getSpeedKph()).headingDeg(event.getHeadingDeg()).accuracyM(event.getAccuracyM()).satellites(event.getSatellites())
                .ignition(event.getIgnition()).voltageMv(event.getVoltageMv()).gsmSignal(event.getGsmSignal()).odometerM(event.getOdometerM())
                .powerCut(event.getPowerCut()).gpsFix(event.getGpsFix()).alarm(event.getAlarm()).lowInternalBattery(event.getLowInternalBattery()).fuelLevelPct(event.getReportedFuelPct()).rawPayload(event.getRawPayload()).build();
            if(job.alarmOnly())rules.evaluateAlarmsCommitted(frame,device);else rules.evaluateCommitted(frame,device);
            finish(job);
        });}catch(RuntimeException failure){
            String error=failure.getClass().getSimpleName();if(error.length()>100)error=error.substring(0,100);
            boolean dead=job.attempts()>=MAX_ATTEMPTS;
            long delay=Math.min(300,1L<<Math.min(job.attempts(),8));
            if(dead)log.error("Telemetry alert job {} is dead after {} attempts ({})",job.id(),job.attempts(),error);
            final String safeError=error;
            if(dead)tx.executeWithoutResult(status->jdbc.update("UPDATE telemetry_alert_jobs SET status='DEAD',last_error=:error,next_attempt=NULL WHERE event_id=:id AND status IN ('PENDING','RETRY')",
                Map.of("error",safeError,"id",job.id())));
            else tx.executeWithoutResult(status->jdbc.update("UPDATE telemetry_alert_jobs SET status='RETRY',last_error=:error,next_attempt=:next WHERE event_id=:id AND status IN ('PENDING','RETRY')",
                Map.of("error",safeError,"next",Timestamp.from(Instant.now().plusSeconds(delay)),"id",job.id())));
        }
    }

    /** Evaluated or skipped (pre-transfer / account changed) work leaves the queue. */
    private void finish(Candidate job){
        jdbc.update("DELETE FROM telemetry_alert_jobs WHERE event_id=:id",Map.of("id",job.id()));
    }

    /** Jobs whose final attempt was interrupted (lease expired with no attempts left) become DEAD instead of blocking. */
    int expireExhausted(){
        Integer changed=tx.execute(status->jdbc.update("UPDATE telemetry_alert_jobs SET status='DEAD',last_error=COALESCE(last_error,'LeaseExpired'),next_attempt=NULL WHERE status IN ('PENDING','RETRY') AND attempts>=:max AND next_attempt<=:now",
            Map.of("max",MAX_ATTEMPTS,"now",Timestamp.from(Instant.now()))));
        return changed==null?0:changed;
    }
}
