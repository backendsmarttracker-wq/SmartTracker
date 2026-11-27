package com.trackpro.alert.service;

import com.trackpro.model.DeviceAlert;
import com.trackpro.repository.*;
import com.trackpro.security.RealtimeFleetAccess;
import com.trackpro.service.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;

/** Intent commits with the alert; short leases survive process loss without holding a DB lock over HTTP. */
@Service
public class AlertEmailOutbox {
    private final NamedParameterJdbcTemplate jdbc;
    private final DeviceAlertRepository alerts;
    private final AlertNotificationSettingRepository preferences;
    private final WorkspaceAccessService access;
    private final RealtimeFleetAccess fleet;
    private final ResendEmailClient email;
    private final TransactionTemplate tx;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.licensing.DeviceLicenceGate licences;
    public AlertEmailOutbox(NamedParameterJdbcTemplate jdbc,DeviceAlertRepository alerts,AlertNotificationSettingRepository preferences,
        WorkspaceAccessService access,RealtimeFleetAccess fleet,ResendEmailClient email,PlatformTransactionManager manager){
        this.jdbc=jdbc;this.alerts=alerts;this.preferences=preferences;this.access=access;this.fleet=fleet;this.email=email;
        tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);tx.setTimeout(15);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void enqueue(DeviceAlert alert){
        String key=AlertPreferenceKey.of(alert.getAlertType());if(key==null)return;
        var device=alert.getDevice();String name=device.getVehiclePlate()==null?device.getName():device.getVehiclePlate();
        String subject="Smart Tracker alert";
        String text="Vehicle: "+name+"\nEvent: "+alert.getAlertType()+"\nCaptured: "+alert.getAlertTime()+"\n"+Objects.toString(alert.getMessage(),"");
        var now=Timestamp.from(Instant.now());
        jdbc.update("""
          INSERT INTO alert_email_deliveries(alert_id,user_id,setting_id,recipient,subject,message_text,status,attempts,next_attempt,created_at,updated_at)
          SELECT :alert,s.user_id,s.id,u.email,:subject,:text,'PENDING',0,:now,:now,:now
          FROM alert_notification_settings s JOIN users u ON u.id=s.user_id
          WHERE s.alert_key=:key AND s.email_notifications=true AND u.enabled=true
            AND lower(s.sub_user_name)='all' AND lower(s.vehicle_group_name)='all'
            AND (NOT EXISTS(SELECT 1 FROM alert_notification_setting_vehicles v WHERE v.setting_id=s.id)
                 OR EXISTS(SELECT 1 FROM alert_notification_setting_vehicles v WHERE v.setting_id=s.id AND v.device_id=:device))
            AND NOT EXISTS(SELECT 1 FROM alert_email_deliveries prior WHERE prior.alert_id=:alert AND prior.user_id=s.user_id)
          """,Map.of("alert",alert.getId(),"subject",subject,"text",text,"now",now,"key",key,"device",device.getId()));
    }
    /** Extra recipients named on the matching alert rule; the account admin's rule is their opt-in. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void enqueueRuleRecipients(DeviceAlert alert,UUID rule,Collection<String> recipients){
        if(recipients==null||recipients.isEmpty())return;
        var device=alert.getDevice();String name=device.getVehiclePlate()==null?device.getName():device.getVehiclePlate();
        String text="Vehicle: "+name+"\nEvent: "+alert.getAlertType()+"\nCaptured: "+alert.getAlertTime()+"\n"+Objects.toString(alert.getMessage(),"");
        var now=Timestamp.from(Instant.now());
        for(String recipient:new LinkedHashSet<>(recipients)){
            if(recipient==null||recipient.isBlank()||recipient.length()>320)continue;
            String to=recipient.trim().toLowerCase(Locale.ROOT);
            jdbc.update("INSERT INTO alert_rule_email_deliveries(alert_id,recipient,rule_id,subject,message_text,status,attempts,next_attempt,created_at,updated_at)"
                +" SELECT :alert,:recipient,:rule,:subject,:text,'PENDING',0,:now,:now,:now"
                +" WHERE NOT EXISTS(SELECT 1 FROM alert_rule_email_deliveries prior WHERE prior.alert_id=:alert AND prior.recipient=:recipient)",
                new MapSqlParameterSource("alert",alert.getId()).addValue("recipient",to).addValue("rule",rule).addValue("subject","Smart Tracker alert")
                    .addValue("text",text).addValue("now",now));
        }
    }
    private record RuleWork(UUID alert,String recipient,UUID rule,String subject,String text,int attempts,Instant created,UUID token){}
    private MapSqlParameterSource ruleIds(RuleWork work){return new MapSqlParameterSource("alert",work.alert()).addValue("recipient",work.recipient());}
    private RuleWork claimRule(){return tx.execute(status->{
        var now=Timestamp.from(Instant.now());var token=UUID.randomUUID();
        var rows=jdbc.query("SELECT * FROM alert_rule_email_deliveries WHERE (status IN ('PENDING','RETRY') AND next_attempt<=:now) OR (status='RUNNING' AND lease_until<=:now)"
            +" ORDER BY created_at,alert_id,recipient LIMIT 1 FOR UPDATE SKIP LOCKED",Map.of("now",now),
            (r,n)->new RuleWork(r.getObject("alert_id",UUID.class),r.getString("recipient"),r.getObject("rule_id",UUID.class),
                r.getString("subject"),r.getString("message_text"),r.getInt("attempts")+1,r.getTimestamp("created_at").toInstant(),token));
        if(rows.isEmpty())return null;var work=rows.get(0);
        jdbc.update("UPDATE alert_rule_email_deliveries SET status='RUNNING',attempts=:attempts,lease_token=:token,lease_until=:lease,updated_at=:now WHERE alert_id=:alert AND recipient=:recipient",
            ruleIds(work).addValue("attempts",work.attempts()).addValue("token",token).addValue("lease",Timestamp.from(Instant.now().plusSeconds(120))).addValue("now",now));
        return work;
    });}
    /** The rule must still exist, be enabled, email-enabled and still name this recipient when the job runs. */
    private boolean rulePermits(RuleWork work){return Boolean.TRUE.equals(tx.execute(status->{
        var alert=alerts.findById(work.alert()).orElse(null);
        if(alert==null||!fuelConfirmed(alert)||licences!=null&&!licences.permits(alert.getDevice().getId(),AlertPreferenceKey.module(alert.getAlertType())))return false;
        var rows=jdbc.queryForList("SELECT enabled,notify_email,CAST(emails AS VARCHAR(8000)) AS emails FROM alert_rules WHERE id=:rule",Map.of("rule",work.rule()));
        if(rows.isEmpty())return false;var row=rows.get(0);
        return Boolean.TRUE.equals(row.get("enabled"))&&Boolean.TRUE.equals(row.get("notify_email"))
            &&String.valueOf(row.get("emails")).toLowerCase(Locale.ROOT).contains("\""+work.recipient()+"\"");
    }));}
    private void finishRule(RuleWork work,String state,String provider,String error){tx.executeWithoutResult(status->jdbc.update(
        "UPDATE alert_rule_email_deliveries SET status=:state,provider_id=:provider,last_error=:error,next_attempt=:next,lease_token=NULL,lease_until=NULL,updated_at=:now"
        +" WHERE alert_id=:alert AND recipient=:recipient AND lease_token=:token AND status='RUNNING'",
        ruleIds(work).addValue("state",state).addValue("provider",provider).addValue("error",error).addValue("token",work.token()).addValue("now",Timestamp.from(Instant.now()))
        .addValue("next",state.equals("RETRY")?Timestamp.from(Instant.now().plusSeconds(Math.min(1800,30L<<Math.min(work.attempts(),5)))):null)));}
    public boolean runOneRule(){
        RuleWork work=claimRule();if(work==null)return false;
        try{
            if(work.attempts()>8||work.created().isBefore(Instant.now().minusSeconds(23*3600))){finishRule(work,"FAILED",null,"Delivery window or retry limit exceeded");return true;}
            if(!rulePermits(work)){finishRule(work,"SKIPPED",null,"Rule or recipients changed");return true;}
            String id=email.sendAlert(work.recipient(),work.subject(),"<pre>"+escape(work.text())+"</pre>",work.text(),"alert/"+work.alert()+"/rule/"+work.recipient());
            finishRule(work,"ACCEPTED",id,null);
        }catch(RuntimeException unavailable){
            finishRule(work,work.attempts()>=8?"FAILED":"RETRY",null,"Email delivery unavailable");
        }
        return true;
    }
    private record Work(UUID alert,UUID user,UUID setting,String recipient,String subject,String text,int attempts,Instant created,UUID token){}
    private Work claim(){return tx.execute(status->{
        var now=Timestamp.from(Instant.now());var token=UUID.randomUUID();
        var rows=jdbc.query("""
          SELECT * FROM alert_email_deliveries WHERE
            (status IN ('PENDING','RETRY') AND next_attempt<=:now) OR (status='RUNNING' AND lease_until<=:now)
          ORDER BY created_at,alert_id,user_id LIMIT 1 FOR UPDATE SKIP LOCKED
          """,Map.of("now",now),(r,n)->new Work(r.getObject("alert_id",UUID.class),r.getObject("user_id",UUID.class),r.getObject("setting_id",UUID.class),
            r.getString("recipient"),r.getString("subject"),r.getString("message_text"),r.getInt("attempts")+1,r.getTimestamp("created_at").toInstant(),token));
        if(rows.isEmpty())return null;var work=rows.get(0);
        jdbc.update("UPDATE alert_email_deliveries SET status='RUNNING',attempts=:attempts,lease_token=:token,lease_until=:lease,updated_at=:now WHERE alert_id=:alert AND user_id=:user",
            ids(work).addValue("attempts",work.attempts()).addValue("token",token).addValue("lease",Timestamp.from(Instant.now().plusSeconds(120))).addValue("now",now));
        return work;
    });}
    private boolean permitted(Work work){return Boolean.TRUE.equals(tx.execute(status->{
        var alert=alerts.findById(work.alert()).orElse(null);var setting=preferences.findById(work.setting()).orElse(null);
        var actor=access.snapshot(work.user()).orElse(null);
        if(alert==null||setting==null||actor==null||!Objects.equals(actor.email(),work.recipient())||!setting.isEmailNotifications()
            ||!setting.getUser().getId().equals(work.user())||!Objects.equals(setting.getAlertKey(),AlertPreferenceKey.of(alert.getAlertType()))
            ||!"all".equalsIgnoreCase(setting.getSubUserName())||!"all".equalsIgnoreCase(setting.getVehicleGroupName()))return false;
        if(!fuelConfirmed(alert))return false;
        UUID device=alert.getDevice().getId();if(!setting.getVehicleIds().isEmpty()&&!setting.getVehicleIds().contains(device))return false;
        String module=AlertPreferenceKey.module(alert.getAlertType());String route=module.equals("fuel")?"/api/v1/fuel":module.equals("video")?"/api/v1/dashcams":"/api/v1/live-tracking/objects";
        if(!actor.permits(route,"GET")||!fleet.deviceEvent(work.user(),device,module,alert.getAlertTime()))return false;
        if(setting.isTripsOnly())return Boolean.TRUE.equals(jdbc.queryForObject("SELECT count(*)>0 FROM trips WHERE device_id=:device AND started_at<=:at AND (ended_at IS NULL OR ended_at>=:at)",Map.of("device",device,"at",Timestamp.from(alert.getAlertTime())),Boolean.class));
        return true;
    }));}
    private MapSqlParameterSource ids(Work work){return new MapSqlParameterSource("alert",work.alert()).addValue("user",work.user());}
    private boolean fuelConfirmed(DeviceAlert alert){
        return alert.getFuelEventId()==null||Boolean.TRUE.equals(jdbc.queryForObject("SELECT count(*)>0 FROM fuel_detections e JOIN devices d ON d.id=e.device_id WHERE e.id=:id AND e.status='CONFIRMED' AND e.organisation_id=d.organisation_id AND (d.data_visible_from IS NULL OR e.event_time>=d.data_visible_from)",Map.of("id",alert.getFuelEventId()),Boolean.class));
    }
    private void finish(Work work,String state,String provider,String error){tx.executeWithoutResult(status->{jdbc.update("""
        UPDATE alert_email_deliveries SET status=:state,provider_id=:provider,last_error=:error,next_attempt=:next,
          lease_token=NULL,lease_until=NULL,updated_at=:now WHERE alert_id=:alert AND user_id=:user AND lease_token=:token AND status='RUNNING'
        """,ids(work).addValue("state",state).addValue("provider",provider).addValue("error",error).addValue("token",work.token()).addValue("now",Timestamp.from(Instant.now()))
        .addValue("next",state.equals("RETRY")?Timestamp.from(Instant.now().plusSeconds(Math.min(1800,30L<<Math.min(work.attempts(),5)))):null));
        if(provider!=null)reconcileProvider(provider);
    });}
    /** Called only after the signed callback verifier and durable webhook receipt guard. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void providerEvent(String provider,String event){
        if(provider==null||!provider.matches("[A-Za-z0-9_-]{1,160}"))return;
        String state;int rank;
        switch(event){case "delivered"-> {state="DELIVERED";rank=1;}case "bounced","failed","suppressed"->{state=event.toUpperCase(Locale.ROOT);rank=2;}case "complained"->{state="COMPLAINED";rank=3;}default->{return;}}
        var params=new MapSqlParameterSource("provider",provider).addValue("state",state).addValue("rank",rank).addValue("now",Timestamp.from(Instant.now()));
        var rows=jdbc.queryForList("SELECT precedence FROM alert_email_provider_events WHERE provider_id=:provider FOR UPDATE",params,Integer.class);
        if(rows.isEmpty())jdbc.update("INSERT INTO alert_email_provider_events(provider_id,state,precedence,updated_at) VALUES(:provider,:state,:rank,:now)",params);
        else if(rows.get(0)<rank)jdbc.update("UPDATE alert_email_provider_events SET state=:state,precedence=:rank,updated_at=:now WHERE provider_id=:provider",params);
        reconcileProvider(provider);
    }
    private void reconcileProvider(String provider){
        jdbc.update("UPDATE alert_email_deliveries SET provider_state=(SELECT state FROM alert_email_provider_events WHERE provider_id=:provider) WHERE provider_id=:provider AND EXISTS(SELECT 1 FROM alert_email_provider_events WHERE provider_id=:provider)",Map.of("provider",provider));
    }
    @Scheduled(initialDelayString="${trackpro.alert-email.initial-delay-ms:10000}",fixedDelayString="${trackpro.alert-email.interval-ms:5000}")
    public void drain(){for(int i=0;i<20;i++)if(!runOne())break;for(int i=0;i<20;i++)if(!runOneRule())break;}
    public boolean runOne(){
        Work work=claim();if(work==null)return false;
        try{
            // Stop well inside the provider's 24-hour idempotency retention; never silently resend an ambiguous old job.
            if(work.attempts()>8||work.created().isBefore(Instant.now().minusSeconds(23*3600))){finish(work,"FAILED",null,"Delivery window or retry limit exceeded");return true;}
            if(!permitted(work)){finish(work,"SKIPPED",null,"Recipient preferences or access changed");return true;}
            String id=email.sendAlert(work.recipient(),work.subject(),"<pre>"+escape(work.text())+"</pre>",work.text(),"alert/"+work.alert()+"/"+work.user());
            finish(work,"ACCEPTED",id,null);
        }catch(RuntimeException unavailable){
            finish(work,work.attempts()>=8?"FAILED":"RETRY",null,"Email delivery unavailable");
        }
        return true;
    }
    private static String escape(String text){return text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");}
}
