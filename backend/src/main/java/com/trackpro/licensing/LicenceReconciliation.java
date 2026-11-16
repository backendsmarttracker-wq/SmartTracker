package com.trackpro.licensing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.*;
import com.trackpro.model.RoleName;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only conservation and ownership checks. Findings never mint, erase or repair inventory. */
@Service @Transactional(readOnly=true)
public class LicenceReconciliation {
    private final NamedParameterJdbcTemplate jdbc;private final ObjectMapper mapper;private final UserRepository users;
    public LicenceReconciliation(NamedParameterJdbcTemplate jdbc,ObjectMapper mapper,UserRepository users){this.jdbc=jdbc;this.mapper=mapper;this.users=users;}
    public record Check(UUID id,String organisationName,String planName,Long issued,long held,long active,long available,long invalid,String status){}
    public Page<Check> list(int page,int size,String search){
        var actor=users.findById(CurrentUser.userId()).orElseThrow(()->new UnauthorizedException("Account unavailable"));
        if(!actor.isEnabled()||actor.getRoles().stream().noneMatch(role->role.getName()==RoleName.SUPER_ADMIN))throw new AccessDeniedException("Only the protected root can reconcile inventory");
        if(page<0||page>10000||size<1||size>100||search==null||search.length()>200)throw new BadRequestException("Choose a page size of 1–100 and a search of at most 200 characters");
        var params=new MapSqlParameterSource("search","%"+search.trim().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%")
                .addValue("limit",size).addValue("offset",Math.multiplyExact(page,size)).addValue("now",LicenceTime.bind(Instant.now()));
        String where=" FROM licence_packs p JOIN organisations o ON o.id=p.organisation_id WHERE p.source_pack_id IS NULL AND (lower(o.name) LIKE :search ESCAPE '!' OR lower(p.plan) LIKE :search ESCAPE '!')";
        long total=jdbc.queryForObject("SELECT count(*)"+where,params,Long.class);
        var origins=jdbc.queryForList("SELECT p.id"+where+" ORDER BY p.created_at DESC,p.id LIMIT :limit OFFSET :offset",params,UUID.class);
        if(origins.isEmpty())return new PageImpl<>(List.of(),PageRequest.of(page,size),total);
        params.addValue("ids",origins);
        var issued=new HashMap<UUID,Long>();var ambiguous=new HashSet<UUID>();
        // One aggregate row per origin, not an unbounded collection of historical audit entries.
        for(var audit:jdbc.queryForList("SELECT subject_id,count(*) AS matches,min(details) AS details FROM security_audit_events WHERE event_type='LICENCE_ISSUED' AND subject_id IN (:ids) GROUP BY subject_id",params)){
            UUID id=(UUID)audit.get("subject_id");
            try{var node=mapper.readTree(String.valueOf(audit.get("details"))).path("quantity");
                if(((Number)audit.get("matches")).longValue()!=1||!node.isIntegralNumber()||!node.canConvertToLong()||node.asLong()<1||node.asLong()>1000)ambiguous.add(id);else issued.put(id,node.asLong());
            }catch(Exception invalid){ambiguous.add(id);}
        }
        var checks=jdbc.query("""
            WITH RECURSIVE lineage(mint_id,pack_id,depth) AS (
                SELECT id,id,0 FROM licence_packs WHERE id IN (:ids)
                UNION ALL SELECT l.mint_id,p.id,l.depth+1 FROM licence_packs p JOIN lineage l ON p.source_pack_id=l.pack_id WHERE l.depth<32
            ) SELECT p.id,o.name,p.plan,count(s.id) AS held,
                sum(CASE WHEN s.device_id IS NOT NULL AND s.expires_at>:now AND current_pack.revoked=false THEN 1 ELSE 0 END) AS active,
                sum(CASE WHEN s.id IS NOT NULL AND s.device_id IS NULL AND s.remaining_seconds>0 AND current_pack.revoked=false THEN 1 ELSE 0 END) AS available,
                sum(CASE WHEN s.id IS NOT NULL AND (
                    current_pack.id IS NULL OR NOT EXISTS(SELECT 1 FROM lineage l WHERE l.mint_id=p.id AND l.pack_id=s.pack_id)
                    OR (p.revoked=true AND current_pack.revoked=false)
                    OR (s.device_id IS NOT NULL AND (d.id IS NULL OR d.organisation_id<>current_pack.organisation_id OR d.organisation_id IS NULL OR s.assigned_at IS NULL OR s.expires_at IS NULL OR s.expires_at<s.assigned_at))
                    OR (s.device_id IS NULL AND (s.assigned_at IS NOT NULL OR s.expires_at IS NOT NULL)) OR s.remaining_seconds<0
                ) THEN 1 ELSE 0 END) AS invalid
            FROM licence_packs p JOIN organisations o ON o.id=p.organisation_id LEFT JOIN licence_slots s ON s.mint_pack_id=p.id
            LEFT JOIN licence_packs current_pack ON current_pack.id=s.pack_id LEFT JOIN devices d ON d.id=s.device_id
            WHERE p.id IN (:ids) GROUP BY p.id,o.name,p.plan ORDER BY p.id
            """,params,(r,n)->{
                UUID id=r.getObject("id",UUID.class);Long expected=issued.get(id);long held=r.getLong("held"),invalid=r.getLong("invalid");
                String state=invalid>0||expected!=null&&expected!=held?"Needs attention":expected==null||ambiguous.contains(id)?"Audit unavailable":"Balanced";
                return new Check(id,r.getString("name"),LicencePlan.parse(r.getString("plan")).label(),expected,held,r.getLong("active"),r.getLong("available"),invalid,state);
            });
        var order=new HashMap<UUID,Integer>();for(int i=0;i<origins.size();i++)order.put(origins.get(i),i);checks.sort(Comparator.comparingInt(row->order.get(row.id())));
        return new PageImpl<>(checks,PageRequest.of(page,size),total);
    }
}
