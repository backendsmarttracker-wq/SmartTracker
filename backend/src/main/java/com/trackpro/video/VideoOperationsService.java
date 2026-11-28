package com.trackpro.video;

import com.trackpro.security.CurrentUser;
import com.trackpro.service.ResendEmailClient;
import com.trackpro.service.SqlInstant;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Durable incident counters and notification leases; provider I/O never holds a database lock. */
@Service
public class VideoOperationsService {
    public record Work(UUID id,String check,UUID incident,String recipient,int attempt,Instant created,UUID lease){}
    private final JdbcTemplate jdbc;private final ResendEmailClient email;private final TransactionTemplate tx;private final List<String> recipients;
    public VideoOperationsService(JdbcTemplate jdbc,ResendEmailClient email,PlatformTransactionManager manager,@Value("${VIDEO_HEALTH_EMAIL_RECIPIENTS:}") String recipients){
        this.jdbc=jdbc;this.email=email;tx=new TransactionTemplate(manager);tx.setTimeout(15);tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var parsed=new LinkedHashSet<String>();for(String item:Objects.toString(recipients,"").split(",")){String address=item.trim().toLowerCase(Locale.ROOT);if(address.isEmpty())continue;if(!address.matches("[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9.-]+\\.[a-z]{2,63}")||address.length()>320||!parsed.contains(address)&&parsed.size()>=20)throw new IllegalArgumentException("Configure at most 20 valid video operations email recipients");parsed.add(address);}this.recipients=List.copyOf(parsed);
    }
    void record(String key,boolean healthy,String detail,Instant now){
        record(key,healthy,detail,now,true);
    }
    void record(String key,boolean healthy,String detail,Instant now,boolean emailEligible){
        if(!key.matches("[a-z_]{1,50}")||detail==null||!detail.matches("[A-Za-z0-9 _-]{1,120}"))throw new IllegalArgumentException("Invalid health check identity");
        tx.executeWithoutResult(status->{
            jdbc.queryForList("SELECT id FROM video_operations_budget WHERE id=1 FOR UPDATE");var rows=jdbc.queryForList("SELECT * FROM video_health_checks WHERE check_key=? FOR UPDATE",key);
            if(!rows.isEmpty()&&SqlInstant.read(rows.get(0).get("checked_at")).isAfter(now.minusSeconds(30)))return;
            boolean wasFailing=!rows.isEmpty()&&"FAILED".equals(rows.get(0).get("state"));int failures=healthy?0:wasFailing?((Number)rows.get(0).get("consecutive_failures")).intValue()+1:1;
            UUID incident=healthy?null:wasFailing?(UUID)rows.get(0).get("incident_id"):UUID.randomUUID();Instant first=healthy?null:wasFailing?SqlInstant.read(rows.get(0).get("first_failed_at")):now;
            if(rows.isEmpty())jdbc.update("INSERT INTO video_health_checks(check_key,state,detail,email_eligible,consecutive_failures,incident_id,first_failed_at,checked_at) VALUES(?,?,?,?,?,?,?,?)",key,healthy?"HEALTHY":"FAILED",detail,emailEligible,failures,incident,time(first),time(now));
            else jdbc.update("UPDATE video_health_checks SET state=?,detail=?,email_eligible=?,consecutive_failures=?,incident_id=?,first_failed_at=?,checked_at=?,notice_queued_at=CASE WHEN ? THEN NULL ELSE notice_queued_at END WHERE check_key=?",healthy?"HEALTHY":"FAILED",detail,emailEligible,failures,incident,time(first),time(now),healthy,key);
            if(healthy){jdbc.update("UPDATE video_health_deliveries SET status='SKIPPED',last_error='Check recovered before delivery',lease_token=NULL,lease_until=NULL,updated_at=CURRENT_TIMESTAMP WHERE check_key=? AND status IN ('PENDING','RETRY')",key);return;}
            if(!emailEligible||failures<2)return;
            for(String recipient:recipients)if(jdbc.queryForList("SELECT id FROM video_health_deliveries WHERE check_key=? AND incident_id=? AND recipient=?",key,incident,recipient).isEmpty())jdbc.update("INSERT INTO video_health_deliveries(id,check_key,incident_id,recipient,next_attempt_at) VALUES(?,?,?,?,?)",UUID.randomUUID(),key,incident,recipient,time(now));
            if(!recipients.isEmpty())jdbc.update("UPDATE video_health_checks SET notice_queued_at=coalesce(notice_queued_at,?) WHERE check_key=?",time(now),key);
        });
    }
    private static Timestamp time(Instant at){return at==null?null:Timestamp.from(at);}
    Work claim(Instant now){return tx.execute(status->{
        var rows=jdbc.queryForList("SELECT * FROM video_health_deliveries WHERE ((status IN ('PENDING','RETRY') AND next_attempt_at<=?) OR (status='RUNNING' AND lease_until<=?)) ORDER BY next_attempt_at,id LIMIT 1 FOR UPDATE SKIP LOCKED",time(now),time(now));if(rows.isEmpty())return null;var row=rows.get(0);UUID lease=UUID.randomUUID(),id=(UUID)row.get("id");int attempt=((Number)row.get("attempts")).intValue()+1;
        jdbc.update("UPDATE video_health_deliveries SET status='RUNNING',attempts=?,lease_token=?,lease_until=?,updated_at=? WHERE id=?",attempt,lease,time(now.plusSeconds(120)),time(now),id);return new Work(id,(String)row.get("check_key"),(UUID)row.get("incident_id"),(String)row.get("recipient"),attempt,SqlInstant.read(row.get("created_at")),lease);
    });}
    private void finish(Work work,String state,String provider,String error,Instant now){jdbc.update("UPDATE video_health_deliveries SET status=?,provider_id=?,last_error=?,next_attempt_at=?,lease_token=NULL,lease_until=NULL,updated_at=? WHERE id=? AND status='RUNNING' AND lease_token=?",state,provider==null?null:provider.substring(0,Math.min(160,provider.length())),error,time(now.plusSeconds(Math.min(1800,30L<<Math.min(5,work.attempt())))),time(now),work.id(),work.lease());}
    public boolean deliverOne(){return deliverOne(Instant.now());}
    boolean deliverOne(Instant now){
        var work=claim(now);if(work==null)return false;
        var checks=jdbc.queryForList("SELECT state,detail,email_eligible,consecutive_failures,first_failed_at FROM video_health_checks WHERE check_key=? AND incident_id=?",work.check(),work.incident());
        if(!recipients.contains(work.recipient())||checks.isEmpty()||!Boolean.TRUE.equals(checks.get(0).get("email_eligible"))||!"FAILED".equals(checks.get(0).get("state"))||((Number)checks.get(0).get("consecutive_failures")).intValue()<2){finish(work,"SKIPPED",null,"Check recovered or recipient changed",now);return true;}
        if(work.attempt()>6||work.created().isBefore(now.minusSeconds(23*3600))){finish(work,"FAILED",null,"Operations notification retry window exceeded",now);return true;}
        try{var check=checks.get(0);String text="Smart Tracker video operations\nCheck: "+work.check()+"\nState: "+check.get("detail")+"\nConsecutive failed checks: "+check.get("consecutive_failures")+"\nFirst failure: "+SqlInstant.read(check.get("first_failed_at"))+"\nReview the platform video operations dashboard. No credentials or media links are included.";
            String provider=email.sendAlert(work.recipient(),"Smart Tracker video service needs attention","<pre>"+text+"</pre>",text,"video-health/"+work.id());finish(work,"ACCEPTED",provider,null,now);
        }catch(RuntimeException unavailable){finish(work,work.attempt()>=6?"FAILED":"RETRY",null,"Operations email delivery unavailable",now);}return true;
    }
    public Map<String,Object> overview(){
        if(!CurrentUser.isRoot())throw new AccessDeniedException("Platform administrator access required");
        var result=new LinkedHashMap<String,Object>();result.put("checks",jdbc.queryForList("SELECT check_key,state,detail,email_eligible,consecutive_failures,first_failed_at,notice_queued_at,checked_at FROM video_health_checks ORDER BY check_key"));result.put("emailRecipientsConfigured",!recipients.isEmpty());
        result.put("storage",jdbc.queryForMap("SELECT count(*) AS catalogue_files,coalesce(sum(CASE WHEN deleted_at IS NULL AND upload_state IN ('STORED','DELETING') THEN size_bytes ELSE 0 END),0) AS retained_bytes,coalesce(sum(CASE WHEN deleted_at IS NULL AND upload_state IN ('PENDING','UPLOADING','RETRY') THEN size_bytes ELSE 0 END),0) AS pending_upload_bytes,coalesce(sum(CASE WHEN deleted_at IS NULL AND legal_hold=true THEN size_bytes ELSE 0 END),0) AS held_bytes,coalesce(sum(CASE WHEN deleted_at IS NULL AND upload_state IN ('PENDING','UPLOADING','RETRY') THEN 1 ELSE 0 END),0) AS pending_upload_files,coalesce(sum(CASE WHEN deleted_at IS NULL AND processing_state='REVIEW' THEN 1 ELSE 0 END),0) AS processing_review_files,coalesce(sum(CASE WHEN deleted_at IS NULL AND legal_hold=false AND expires_at<CURRENT_TIMESTAMP AND upload_state IN ('STORED','DELETING') THEN 1 ELSE 0 END),0) AS expired_files_pending_delete FROM video_media"));
        result.put("retention",jdbc.queryForList("SELECT retention_class,count(*) AS files,coalesce(sum(size_bytes),0) AS bytes FROM video_media WHERE deleted_at IS NULL AND upload_state IN ('STORED','DELETING') GROUP BY retention_class ORDER BY retention_class"));
        result.put("deliveries",jdbc.queryForList("SELECT status,count(*) AS notices FROM video_health_deliveries GROUP BY status ORDER BY status"));result.put("recoveryIssues",jdbc.queryForList("SELECT media_id,device_id,source_media_id,reason,first_noticed_at,last_noticed_at FROM video_recovery_issues WHERE resolved_at IS NULL ORDER BY first_noticed_at LIMIT 100"));return result;
    }
}
