package com.trackpro.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.telemetry.TelemetryService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Arrival-id intake plus a continuously paged audit of retained history, including late commits below a cursor. */
@Service
public class TrackingGatewayWorker {
    private static final Logger log=LoggerFactory.getLogger(TrackingGatewayWorker.class);
    private final GatewayHistoryReader history;private final JdbcTemplate jdbc;private final DeviceRepository devices;
    private final TelemetryService telemetry;private final ObjectMapper mapper;private final TransactionTemplate tx;
    public TrackingGatewayWorker(GatewayHistoryReader history,JdbcTemplate jdbc,DeviceRepository devices,
                                 TelemetryService telemetry,ObjectMapper mapper,PlatformTransactionManager manager){
        this.history=history;this.jdbc=jdbc;this.devices=devices;this.telemetry=telemetry;this.mapper=mapper;
        tx=new TransactionTemplate(manager);tx.setTimeout(20);
    }
    public record Link(UUID device,long provider,Instant since,long cursor,long auditCursor){}
    @Scheduled(fixedDelayString="${trackpro.gateway.poll-ms:5000}",initialDelayString="${trackpro.gateway.initial-delay-ms:15000}")
    public void poll(){run(false);}
    @Scheduled(fixedDelayString="${trackpro.gateway.audit-ms:30000}",initialDelayString="${trackpro.gateway.audit-initial-delay-ms:30000}")
    public void audit(){run(true);}
    private void run(boolean audit){
        if(!history.enabled())return;
        var links=jdbc.query("""
            SELECT g.* FROM tracking_gateway_devices g JOIN devices d ON d.id=g.device_id
            WHERE (g.enabled=true OR g.pending_native=true) AND d.archived_at IS NULL
            ORDER BY g.last_attempt_at NULLS FIRST,g.device_id LIMIT 50
            """,(row,n)->new Link(row.getObject("device_id",UUID.class),row.getLong("provider_device_id"),
                row.getTimestamp("effective_from").toInstant(),row.getLong("position_cursor"),row.getLong("audit_cursor")));
        for(var link:links){
            try{
                jdbc.update("UPDATE tracking_gateway_devices SET last_attempt_at=CURRENT_TIMESTAMP WHERE device_id=?",link.device());
                var rows=history.page(link.provider(),audit?link.auditCursor():link.cursor(),link.since(),audit?100:250);
                for(var row:rows)tx.executeWithoutResult(status->accept(link,row,audit));
                if(rows.isEmpty()&&audit)jdbc.update("UPDATE tracking_gateway_devices SET audit_cursor=0 WHERE device_id=? AND audit_cursor=?",link.device(),link.auditCursor());
                jdbc.update("UPDATE tracking_gateway_devices SET last_success_at=CURRENT_TIMESTAMP,last_error=NULL WHERE device_id=?",link.device());
            }catch(RuntimeException failure){
                // Record a class, never a SQL message, attribute payload, identifier or credential.
                jdbc.update("UPDATE tracking_gateway_devices SET last_error=? WHERE device_id=?",failure.getClass().getSimpleName(),link.device());
                log.warn("Gateway history batch failed ({})",failure.getClass().getSimpleName());
            }
        }
    }
    private void accept(Link link,GatewayHistoryReader.Position p,boolean audit){
        // Device -> link -> tank is the same lock order used by enrolment and ownership changes.
        jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",link.device());
        var state=jdbc.queryForList("SELECT enabled,activated_at,pending_native,provider_device_id,effective_from FROM tracking_gateway_devices WHERE device_id=? FOR UPDATE",link.device());
        if(state.isEmpty()||!Boolean.TRUE.equals(state.get(0).get("enabled"))&&!Boolean.TRUE.equals(state.get(0).get("pending_native"))||((Number)state.get(0).get("provider_device_id")).longValue()!=p.deviceId())return;
        var device=devices.findById(link.device()).orElseThrow();
        if(!device.getImei().equals(p.uniqueId()))throw new IllegalStateException("Gateway device identity mismatch");
        if(device.getOrganisation()==null)throw new IllegalStateException("Gateway tracker requires an owning account");
        int inserted=jdbc.update("INSERT INTO tracking_gateway_receipts(device_id,position_id,event_time,outcome) VALUES(?,?,?,'ACCEPTED') ON CONFLICT DO NOTHING",link.device(),p.id(),Timestamp.from(p.fixTime()));
        if(inserted>0){
            // Pre-transfer backlog is retained in the gateway but never materialised for the new account.
            if(device.getDataVisibleFrom()!=null&&p.fixTime().isBefore(device.getDataVisibleFrom())){
                jdbc.update("UPDATE tracking_gateway_receipts SET outcome='BEFORE_OWNERSHIP' WHERE device_id=? AND position_id=?",link.device(),p.id());
            }else if(p.attributes().path("_gatewayRejected").asBoolean(false)||p.fixTime().isAfter(Instant.now().plusSeconds(300))){
                jdbc.update("UPDATE tracking_gateway_receipts SET outcome='QUARANTINED' WHERE device_id=? AND position_id=?",link.device(),p.id());
            }else{
                var frame=GatewayPositionMapper.frame(p,device.getImei(),mapper);
                var accepted=quality.filter(device,frame);
                if(state.get(0).get("activated_at")==null&&Boolean.TRUE.equals(state.get(0).get("enabled"))&&!Boolean.TRUE.equals(state.get(0).get("pending_native"))&&accepted.latitude()!=null&&accepted.longitude()!=null&&!Boolean.FALSE.equals(accepted.gpsFix())){
                    jdbc.update("UPDATE tracking_gateway_devices SET activated_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP WHERE device_id=?",link.device());
                    state.get(0).put("activated_at",Timestamp.from(Instant.now()));
                }
                boolean shadow=state.get(0).get("activated_at")==null;
                telemetry.ingestGatewayTelemetry(frame,p.serverTime(),shadow);
                if(shadow)jdbc.update("UPDATE tracking_gateway_receipts SET outcome='SHADOW' WHERE device_id=? AND position_id=?",link.device(),p.id());
                jdbc.update("UPDATE tracking_gateway_devices SET last_gateway_at=GREATEST(COALESCE(last_gateway_at,?),?) WHERE device_id=?",Timestamp.from(p.serverTime()),Timestamp.from(p.serverTime()),link.device());
                jdbc.update("""
                    INSERT INTO gateway_sensor_samples(device_id,organisation_id,position_id,event_time,received_at,attributes) VALUES(?,?,?,?,?,?)
                    ON CONFLICT(device_id) DO UPDATE SET organisation_id=EXCLUDED.organisation_id,position_id=EXCLUDED.position_id,
                        event_time=EXCLUDED.event_time,received_at=EXCLUDED.received_at,attributes=EXCLUDED.attributes
                    WHERE gateway_sensor_samples.organisation_id<>EXCLUDED.organisation_id OR gateway_sensor_samples.event_time<EXCLUDED.event_time OR
                        (gateway_sensor_samples.event_time=EXCLUDED.event_time AND gateway_sensor_samples.position_id<EXCLUDED.position_id)
                    """,link.device(),device.getOrganisation().getId(),p.id(),Timestamp.from(p.fixTime()),Timestamp.from(p.serverTime()),p.attributes().toString());
                if(!shadow)ingestFuel(link.device(),device.getOrganisation().getId(),device.getImei(),p);
            }
        }
        String column=audit?"audit_cursor":"position_cursor";
        jdbc.update("UPDATE tracking_gateway_devices SET "+column+"=GREATEST("+column+",?) WHERE device_id=?",p.id(),link.device());
    }
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.telemetry.GpsQualityPolicy quality;
    private void ingestFuel(UUID gateway,UUID account,String imei,GatewayHistoryReader.Position p){
        var sources=jdbc.queryForList("SELECT * FROM fuel_sources WHERE gateway_id=? AND organisation_id=? AND effective_from<=?",gateway,account,Timestamp.from(p.fixTime()));
        for(var source:sources){
            var sensor=devices.findById((UUID)source.get("sensor_id")).orElse(null);
            if(sensor==null||sensor.getOrganisation()==null||!account.equals(sensor.getOrganisation().getId())||sensor.getGatewayDevice()==null||!gateway.equals(sensor.getGatewayDevice().getId()))continue;
            com.fasterxml.jackson.databind.JsonNode curve;
            try{curve=sensor.getFuelCalibrationJson()==null?null:mapper.readTree(sensor.getFuelCalibrationJson());}
            catch(java.io.IOException invalid){curve=null;}
            var value=FuelConversion.convert(p.attributes(),(String)source.get("attribute_key"),(String)source.get("unit"),
                ((Number)source.get("scale")).doubleValue(),((Number)source.get("value_offset")).doubleValue(),sensor.getTankCapacityLiters(),curve);
            if(value.raw()!=null||p.attributes().has((String)source.get("attribute_key")))
                telemetry.ingestMappedFuel(sensor,imei,value.percent(),value.liters(),p.fixTime(),"traccar:"+p.id(),p.serverTime());
        }
    }
}
