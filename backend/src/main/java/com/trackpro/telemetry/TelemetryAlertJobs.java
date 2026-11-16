package com.trackpro.telemetry;
import com.trackpro.alert.service.AlertRuleEvaluator;
import com.trackpro.repository.TelemetryEventRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

/** Raw data and pending work commit together; each ordered rule evaluation commits atomically. */
@Service
public class TelemetryAlertJobs {
    private final NamedParameterJdbcTemplate jdbc;private final TelemetryEventRepository events;private final AlertRuleEvaluator rules;private final TransactionTemplate tx;
    public TelemetryAlertJobs(NamedParameterJdbcTemplate jdbc,TelemetryEventRepository events,AlertRuleEvaluator rules,PlatformTransactionManager manager){
        this.jdbc=jdbc;this.events=events;this.rules=rules;tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);tx.setTimeout(20);
    }
    private record Candidate(UUID id,int attempts,UUID device,Instant eventTime){}
    @Scheduled(initialDelayString="${trackpro.telemetry.alert-jobs.initial-delay-ms:5000}",fixedDelayString="${trackpro.telemetry.alert-jobs.interval-ms:1000}")
    public void drain(){for(int i=0;i<50;i++)if(!runOne())break;}
    public boolean runOne(){
        var selected=new AtomicReference<Candidate>();
        try{return Boolean.TRUE.equals(tx.execute(status->{
            var rows=jdbc.query("""
                SELECT e.id,e.alert_attempts,e.device_id,e.event_time FROM telemetry_events e
                WHERE e.alert_status IN ('PENDING','RETRY') AND e.alert_next_attempt<=:now
                AND NOT EXISTS(SELECT 1 FROM telemetry_events prior WHERE prior.device_id=e.device_id AND prior.alert_status IN ('PENDING','RETRY')
                    AND (prior.received_at<e.received_at OR (prior.received_at=e.received_at AND prior.id<e.id)))
                ORDER BY e.received_at,e.id LIMIT 1 FOR UPDATE SKIP LOCKED
                """,Map.of("now",Timestamp.from(Instant.now())),(r,n)->new Candidate(r.getObject("id",UUID.class),r.getInt("alert_attempts"),r.getObject("device_id",UUID.class),r.getTimestamp("event_time").toInstant()));
            if(rows.isEmpty())return false;var job=rows.get(0);selected.set(job);
            var boundaries=jdbc.query("SELECT data_visible_from FROM devices WHERE id=:id FOR UPDATE",Map.of("id",job.device()),(r,n)->r.getTimestamp(1));
            if(boundaries.isEmpty()||boundaries.get(0)!=null&&job.eventTime().isBefore(boundaries.get(0).toInstant())){
                jdbc.update("UPDATE telemetry_events SET alert_status='SKIPPED',alert_next_attempt=NULL WHERE id=:id",Map.of("id",job.id()));return true;
            }
            var event=events.findById(job.id()).orElseThrow();var device=event.getDevice();
            if(!Objects.equals(event.getIngestAccountId(),device.getOrganisation()==null?null:device.getOrganisation().getId())){
                jdbc.update("UPDATE telemetry_events SET alert_status='SKIPPED',alert_next_attempt=NULL WHERE id=:id",Map.of("id",job.id()));return true;
            }
            var frame=DeviceFrame.builder().imei(device.getImei()).eventTime(event.getEventTime()).latitude(event.getLatitude()).longitude(event.getLongitude())
                .altitudeM(event.getAltitudeM()).speedKph(event.getSpeedKph()).headingDeg(event.getHeadingDeg()).accuracyM(event.getAccuracyM()).satellites(event.getSatellites())
                .ignition(event.getIgnition()).voltageMv(event.getVoltageMv()).gsmSignal(event.getGsmSignal()).odometerM(event.getOdometerM())
                .powerCut(event.getPowerCut()).gpsFix(event.getGpsFix()).fuelLevelPct(event.getReportedFuelPct()).rawPayload(event.getRawPayload()).build();
            rules.evaluateCommitted(frame,device);
            jdbc.update("UPDATE telemetry_events SET alert_status='DONE',alert_error=NULL,alert_next_attempt=NULL WHERE id=:id",Map.of("id",job.id()));return true;
        }));}catch(RuntimeException failure){
            var job=selected.get();if(job==null)throw failure;
            long delay=Math.min(300,1L<<Math.min(job.attempts()+1,8));String error=failure.getClass().getSimpleName();if(error.length()>100)error=error.substring(0,100);
            final String safeError=error;
            tx.executeWithoutResult(status->jdbc.update("UPDATE telemetry_events SET alert_status='RETRY',alert_attempts=least(alert_attempts+1,1000000),alert_error=:error,alert_next_attempt=:next WHERE id=:id AND alert_status IN ('PENDING','RETRY')",
                Map.of("error",safeError,"next",Timestamp.from(Instant.now().plusSeconds(delay)),"id",job.id())));
            return true;
        }
    }
}
