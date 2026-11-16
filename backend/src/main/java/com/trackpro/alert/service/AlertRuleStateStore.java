package com.trackpro.alert.service;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;

/** Rule state commits with generated alerts. Redis availability cannot erase a rule transition. */
@Service @Transactional
public class AlertRuleStateStore {
    private final NamedParameterJdbcTemplate jdbc;
    private final Object resourceKey=new Object();
    public AlertRuleStateStore(NamedParameterJdbcTemplate jdbc){this.jdbc=jdbc;}
    private UUID device(String key){
        if(key==null||key.length()>200)throw new IllegalArgumentException("Invalid alert state key");
        var parts=key.split(":");if(parts.length<3)throw new IllegalArgumentException("Invalid alert state key");
        return UUID.fromString(parts[0].equals("geofence")?parts[2]:parts[1]);
    }
    @SuppressWarnings("unchecked")
    private Map<String,String> state(UUID device){
        var all=(Map<UUID,Map<String,String>>)TransactionSynchronizationManager.getResource(resourceKey);
        if(all==null){all=new HashMap<>();TransactionSynchronizationManager.bindResource(resourceKey,all);
            var snapshot=all;
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void suspend(){TransactionSynchronizationManager.unbindResourceIfPossible(resourceKey);}
                @Override public void resume(){TransactionSynchronizationManager.bindResource(resourceKey,snapshot);}
                @Override public void afterCompletion(int status){TransactionSynchronizationManager.unbindResourceIfPossible(resourceKey);}
            });}
        if(!all.containsKey(device)){
            if(all.size()>=1000)throw new IllegalStateException("Alert state transaction is too large");
            var rows=jdbc.queryForList("SELECT state_key,payload FROM alert_rule_state WHERE device_id=:id AND expires_at>:now LIMIT 4097",Map.of("id",device,"now",java.sql.Timestamp.from(Instant.now())));
            if(rows.size()>4096)throw new IllegalStateException("A tracker has too many alert state keys");
            var values=new HashMap<String,String>();for(var row:rows)values.put(String.valueOf(row.get("state_key")),String.valueOf(row.get("payload")));all.put(device,values);
        }
        return all.get(device);
    }
    public String get(String key){return state(device(key)).get(key);}
    public void put(String key,String value,Duration ttl){
        UUID device=device(key);if(value==null||value.length()>16384||ttl.isNegative()||ttl.isZero()||ttl.compareTo(Duration.ofDays(2))>0)throw new IllegalArgumentException("Invalid alert state value");
        var params=new MapSqlParameterSource("key",key).addValue("id",device).addValue("value",value).addValue("expires",java.sql.Timestamp.from(Instant.now().plus(ttl)));
        int changed=jdbc.update("UPDATE alert_rule_state SET payload=:value,expires_at=:expires WHERE state_key=:key",params);
        if(changed==0){jdbc.update("INSERT INTO alert_rule_state(state_key,device_id,payload,expires_at) VALUES(:key,:id,:value,:expires) ON CONFLICT DO NOTHING",params);jdbc.update("UPDATE alert_rule_state SET payload=:value,expires_at=:expires WHERE state_key=:key",params);}
        state(device).put(key,value);
    }
    public void remove(String key){UUID device=device(key);jdbc.update("DELETE FROM alert_rule_state WHERE state_key=:key",Map.of("key",key));state(device).remove(key);}
    @org.springframework.scheduling.annotation.Scheduled(initialDelay=3600000,fixedDelay=3600000)
    public void removeExpired(){jdbc.update("DELETE FROM alert_rule_state WHERE state_key IN (SELECT state_key FROM alert_rule_state WHERE expires_at<:now ORDER BY expires_at,state_key LIMIT 1000)",Map.of("now",java.sql.Timestamp.from(Instant.now())));}
}
