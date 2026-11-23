package com.trackpro.service;
import com.trackpro.exception.*;
import java.util.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** Registered vehicles consume capacity; attached cameras and fuel sensors do not consume another vehicle slot. */
@Service
public class FleetCapacity {
    private final NamedParameterJdbcTemplate jdbc;
    public FleetCapacity(NamedParameterJdbcTemplate jdbc){this.jdbc=jdbc;}
    private record Account(UUID id,UUID parent,String status,long limit){}
    private List<Account> ancestors(UUID id){
        var found=new ArrayList<Account>();var seen=new HashSet<UUID>();
        while(id!=null){
            if(!seen.add(id)||seen.size()>33)throw new BadRequestException("Invalid account hierarchy");
            var rows=jdbc.query("SELECT id,parent_id,CASE WHEN trial_expires_at<=CURRENT_TIMESTAMP THEN 'Suspended' ELSE status END AS status,vehicle_limit FROM organisations WHERE id=:id",Map.of("id",id),(r,n)->new Account(r.getObject("id",UUID.class),r.getObject("parent_id",UUID.class),r.getString("status"),r.getLong("vehicle_limit")));
            if(rows.isEmpty())throw new NotFoundException("Account not found");var account=rows.get(0);found.add(account);id=account.parent();
        }
        return found;
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void check(UUID existing,UUID destination,String kind,UUID gateway,int quantity){
        if(destination==null||quantity<1||quantity>1000||existing!=null&&quantity!=1)throw new BadRequestException("Choose an account and 1–1000 devices");
        var target=ancestors(destination);var roots=new HashSet<UUID>();roots.add(target.get(target.size()-1).id());
        if(existing!=null){var previous=jdbc.queryForList("SELECT organisation_id FROM devices WHERE id=:id",Map.of("id",existing),UUID.class);if(previous.isEmpty())throw new NotFoundException("Device not found");if(previous.get(0)!=null){var source=ancestors(previous.get(0));roots.add(source.get(source.size()-1).id());}}
        // JDBC does not auto-flush a managed device before acquiring the shared tree lock.
        jdbc.queryForList("SELECT id FROM organisations WHERE id IN (:roots) ORDER BY id FOR UPDATE",Map.of("roots",roots),UUID.class);
        String type=kind==null?"":kind.trim().toLowerCase(Locale.ROOT);boolean counted=!type.equals("fuel sensor")&&(!type.equals("dashcam")||gateway==null);
        for(var account:ancestors(destination)){
            if(!com.trackpro.security.AccountStatus.operational(account.status()))throw new BadRequestException("Destination account or an ancestor is not active");
            if(account.limit()<1)throw new BadRequestException("An administrator must configure the account vehicle limit");
            long before=count(account.id(),null),after=count(account.id(),existing)+(counted?quantity:0);
            if(after>account.limit()&&after>before)throw new BadRequestException("Account vehicle capacity reached. Free a slot or ask an administrator to adjust the limit.");
        }
    }
    private long count(UUID account,UUID excluded){
        var params=new MapSqlParameterSource("account",account);String omit="";if(excluded!=null){params.addValue("excluded",excluded);omit=" AND d.id<>:excluded";}
        return jdbc.queryForObject("""
            WITH RECURSIVE branch(id,depth) AS (
              SELECT id,0 FROM organisations WHERE id=:account
              UNION ALL SELECT o.id,b.depth+1 FROM organisations o JOIN branch b ON o.parent_id=b.id WHERE b.depth<32
            ) SELECT count(*) FROM devices d WHERE d.organisation_id IN (SELECT id FROM branch) AND d.archived_at IS NULL
              AND lower(trim(coalesce(d.device_type,'')))<>'fuel sensor'
              AND (lower(trim(coalesce(d.device_type,'')))<>'dashcam' OR d.gateway_device_id IS NULL)
            """+omit,params,Long.class);
    }
}
