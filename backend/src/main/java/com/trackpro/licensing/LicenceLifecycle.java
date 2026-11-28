package com.trackpro.licensing;

import com.trackpro.exception.*;
import com.trackpro.model.RoleName;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class LicenceLifecycle {
    private final NamedParameterJdbcTemplate jdbc;private final AccountScopeResolver scopes;private final AccountTree tree;
    private final UserRepository users;private final LicenceGateway gateway;private final AuditTrail audit;private final TransactionTemplate independent;
    /** A failed or unavailable renewal is retried only after this pause, so it cannot monopolise a scan batch. */
    public static final java.time.Duration RETRY_BACKOFF=java.time.Duration.ofMinutes(15);
    /** Industry-standard starting policy for every new account: 7 days' grace, renewal 7 days ahead, auto-renew off. */
    public static final int DEFAULT_GRACE_DAYS=7,DEFAULT_LEAD_DAYS=7;
    /** Gives a new account the standard starting policy (no approver: automatic renewal stays off until an admin enables it). */
    public void seedDefault(UUID account){
        jdbc.update("INSERT INTO licence_policies(organisation_id,grace_days,auto_renew,lead_days,token_version,updated_at) SELECT :id,:grace,false,:lead,0,:now WHERE NOT EXISTS(SELECT 1 FROM licence_policies WHERE organisation_id=:id)",
            new MapSqlParameterSource("id",account).addValue("grace",DEFAULT_GRACE_DAYS).addValue("lead",DEFAULT_LEAD_DAYS).addValue("now",LicenceTime.bind(Instant.now())));
    }
    public LicenceLifecycle(NamedParameterJdbcTemplate jdbc,AccountScopeResolver scopes,AccountTree tree,UserRepository users,LicenceGateway gateway,AuditTrail audit,PlatformTransactionManager transactions){
        this.jdbc=jdbc;this.scopes=scopes;this.tree=tree;this.users=users;this.gateway=gateway;this.audit=audit;
        independent=new TransactionTemplate(transactions);independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    public record Policy(UUID organisationId,int graceDays,boolean autoRenew,int leadDays,boolean canChangeGrace,String trialMode,boolean approvalCurrent){}
    private boolean root(){return com.trackpro.security.PlatformRoles.isSuperAdmin(users.findById(CurrentUser.userId()).orElseThrow());}
    @Transactional(readOnly=true)
    public Policy get(UUID account){
        if(account==null||!scopes.resolve(PlatformCapability.LICENCE_READ).permits(account))throw new org.springframework.security.access.AccessDeniedException("Account is outside licence scope");
        var rows=jdbc.queryForList("SELECT * FROM licence_policies WHERE organisation_id=:id",Map.of("id",account));
        if(rows.isEmpty())return new Policy(account,0,false,0,root(),"ISSUED_SEAT",true);
        var row=rows.get(0);boolean automatic=(Boolean)row.get("auto_renew");
        return new Policy(account,((Number)row.get("grace_days")).intValue(),automatic,((Number)row.get("lead_days")).intValue(),root(),"ISSUED_SEAT",!automatic||approvalCurrent(account,row));
    }
    private boolean approvalCurrent(UUID account,Map<String,Object> policy){
        UUID actor=(UUID)policy.get("authorised_by");if(actor==null)return false;
        // Authority is re-verified from the approver's current roles and scope; a password change or new sign-in does not cancel it.
        var user=users.findById(actor).orElse(null);if(user==null||!user.isEnabled())return false;
        try{return scopes.forVerifiedActor(actor,PlatformCapability.LICENCE_DISTRIBUTE).permits(account)&&scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_MANAGE).permits(account);}
        catch(RuntimeException unavailable){return false;}
    }
    @Transactional
    public Policy save(UUID account,int grace,boolean automatic,int lead){
        if(grace<0||grace>30||lead<0||lead>60)throw new BadRequestException("Grace must be 0–30 days and renewal lead 0–60 days");
        if(!scopes.resolve(PlatformCapability.LICENCE_DISTRIBUTE).permits(account)||!scopes.resolve(PlatformCapability.DEVICE_MANAGE).permits(account)||!tree.active(account))throw new org.springframework.security.access.AccessDeniedException("Account lifecycle changes are not permitted");
        // The account lock serializes first policy creation and subsequent changes.
        jdbc.queryForList("SELECT id FROM organisations WHERE id=:id FOR UPDATE",Map.of("id",account));
        var previous=get(account);if(grace!=previous.graceDays()&&!root())throw new org.springframework.security.access.AccessDeniedException("Only root can change grace access");
        var actor=users.findById(CurrentUser.userId()).filter(user->user.isEnabled()).orElseThrow(()->new UnauthorizedException("Account unavailable"));
        var params=new MapSqlParameterSource("id",account).addValue("grace",grace).addValue("auto",automatic).addValue("lead",lead).addValue("actor",actor.getId()).addValue("version",actor.getTokenVersion()).addValue("now",LicenceTime.bind(Instant.now()));
        int changed=jdbc.update("UPDATE licence_policies SET grace_days=:grace,auto_renew=:auto,lead_days=:lead,authorised_by=:actor,token_version=:version,updated_at=:now WHERE organisation_id=:id",params);
        if(changed==0)jdbc.update("INSERT INTO licence_policies(organisation_id,grace_days,auto_renew,lead_days,authorised_by,token_version,updated_at) VALUES(:id,:grace,:auto,:lead,:actor,:version,:now)",params);
        audit.licencePolicy(actor.getId(),account,grace,automatic,lead);return get(account);
    }
    @org.springframework.beans.factory.annotation.Autowired(required=false) private LicenceNotices notices;
    private final java.util.concurrent.atomic.AtomicBoolean running=new java.util.concurrent.atomic.AtomicBoolean();
    @Scheduled(initialDelayString="${trackpro.licence-lifecycle.initial-delay-ms:30000}",fixedDelayString="${trackpro.licence-lifecycle.interval-ms:60000}")
    public void renewDue(){
        if(!running.compareAndSet(false,true))return;
        try{
            Instant now=Instant.now();
            // Lower bound: seats lapsed beyond grace plus a fixed margin are left for an explicit, audited renewal.
            // Backoff: rows attempted recently are skipped, so a persistently failing seat cannot starve the batch.
            var due=jdbc.query("""
              SELECT s.id,s.device_id,s.expires_at FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id
              JOIN licence_policies policy ON policy.organisation_id=p.organisation_id
              WHERE policy.auto_renew=true AND p.revoked=false AND s.device_id IS NOT NULL
                AND s.expires_at<=CAST(:now AS TIMESTAMP WITH TIME ZONE)+(least(policy.lead_days*86400,p.duration_seconds/2)*INTERVAL '1' SECOND)
                AND s.expires_at>=CAST(:now AS TIMESTAMP WITH TIME ZONE)-((policy.grace_days*86400+:margin)*INTERVAL '1' SECOND)
                AND (s.auto_renew_attempted_at IS NULL OR s.auto_renew_attempted_at<=:retryBefore)
              ORDER BY s.auto_renew_attempted_at ASC NULLS FIRST,s.expires_at,s.id LIMIT 100
              """,new MapSqlParameterSource("now",LicenceTime.bind(now)).addValue("margin",LicenceGateway.RENEWAL_LAPSE_MARGIN_SECONDS).addValue("retryBefore",LicenceTime.bind(now.minus(RETRY_BACKOFF))),
              (r,n)->new Due(r.getObject("id",UUID.class),r.getObject("device_id",UUID.class),LicenceTime.read(r.getObject("expires_at"))));
            for(var seat:due){
                try{
                    // Committed on its own before the attempt, so a rollback below still moves this row to the back.
                    Integer marked=independent.execute(status->jdbc.update("UPDATE licence_slots SET auto_renew_attempted_at=:now WHERE id=:id AND device_id=:device AND expires_at=:expiry",
                        new MapSqlParameterSource("now",LicenceTime.bind(Instant.now())).addValue("id",seat.slotId()).addValue("device",seat.deviceId()).addValue("expiry",LicenceTime.bind(seat.expiresAt()))));
                    if(marked==null||marked==0)continue;
                    Boolean renewed=independent.execute(status->gateway.renewAutomatically(seat.deviceId(),seat.expiresAt()));
                    if(!Boolean.TRUE.equals(renewed)&&notices!=null)independent.executeWithoutResult(status->notices.renewalNotPossible(seat.slotId(),seat.deviceId(),seat.expiresAt()));
                }catch(RuntimeException failure){org.slf4j.LoggerFactory.getLogger(getClass()).warn("Automatic renewal unavailable ({})",failure.getClass().getSimpleName());}
            }
        }finally{running.set(false);}
    }
    private record Due(UUID slotId,UUID deviceId,Instant expiresAt){}
}
