package com.trackpro.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.AlertSeverity;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.FleetRecord;
import com.trackpro.repository.FleetRecordRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/** Device-specific policies shared by sensor ingestion and tracker alert evaluation. */
@Service
public class OperationalAlertPolicyService {
    public record FuelPolicy(boolean lowEnabled,double lowPercent,boolean drainEnabled,double drainPercent,int windowMinutes) {}
    public record VideoPolicy(boolean enabled,AlertSeverity minimumSeverity) {}
    private record Snapshot(Instant expires,List<FleetRecord> rows) {}
    private final FleetRecordRepository records;
    private final ObjectMapper mapper;
    private final ConcurrentHashMap<String,Snapshot> cache=new ConcurrentHashMap<>();
    public OperationalAlertPolicyService(FleetRecordRepository records,ObjectMapper mapper){this.records=records;this.mapper=mapper;}
    public FuelPolicy fuel(DeviceEntity device,FuelPolicy defaults){
        JsonNode value=profile(device,"OPS_FUEL_RULE");
        return value==null?defaults:new FuelPolicy(value.path("lowEnabled").asBoolean(),value.path("lowPercent").asDouble(defaults.lowPercent()),value.path("drainEnabled").asBoolean(),value.path("drainPercent").asDouble(defaults.drainPercent()),value.path("windowMinutes").asInt(defaults.windowMinutes()));
    }
    public VideoPolicy video(DeviceEntity device){
        JsonNode value=profile(device,"OPS_VIDEO_RULE");
        return value==null?new VideoPolicy(true,AlertSeverity.LOW):new VideoPolicy(value.path("enabled").asBoolean(),AlertSeverity.valueOf(value.path("minimumSeverity").asText("LOW")));
    }
    private JsonNode profile(DeviceEntity device,String type){
        UUID org=device.getOrganisation()==null?null:device.getOrganisation().getId();
        UUID owner=device.getOwner()==null?null:device.getOwner().getId();
        if(org==null&&owner==null)return null;
        String key=type+":"+(org==null?"owner:"+owner:"org:"+org);
        var snapshot=cache.get(key);
        if(snapshot==null||!snapshot.expires().isAfter(Instant.now())){
            var rows=org==null?records.findByOrganisationIsNullAndCreatedByIdAndRecordTypeOrderByUpdatedAtDesc(owner,type):records.findByOrganisationIdAndRecordTypeOrderByUpdatedAtDesc(org,type);
            if(cache.size()>=1024)cache.entrySet().removeIf(entry->!entry.getValue().expires().isAfter(Instant.now()));
            if(cache.size()>=1024)cache.clear();
            snapshot=new Snapshot(Instant.now().plusSeconds(15),rows);cache.put(key,snapshot);
        }
        for(var record:snapshot.rows()){
            if(!record.isActive())continue;
            try{var payload=mapper.readTree(record.getPayload());if(device.getId().toString().equals(payload.path("deviceId").asText()))return payload;}
            catch(com.fasterxml.jackson.core.JsonProcessingException malformed){throw new IllegalStateException("Alert policy could not be read",malformed);}
        }
        return null;
    }
}
