package com.trackpro.ai.insight;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.ai.FleetToolRegistry;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.DeviceAlert;
import com.trackpro.model.MaintenanceRecord;
import com.trackpro.model.TelemetryEvent;
import com.trackpro.repository.DeviceAlertRepository;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.MaintenanceRepository;
import com.trackpro.repository.TelemetryEventRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FleetInsightEngine {
    private final FleetInsightRepository insights;
    private final DeviceRepository devices;
    private final TelemetryEventRepository telemetry;
    private final DeviceAlertRepository alerts;
    private final MaintenanceRepository maintenance;
    private final ObjectMapper mapper;
    private final InsightScanSource source;
    private final com.trackpro.licensing.DeviceLicenceGate licences;
    private final com.trackpro.security.AccountTree accounts;
    private final org.springframework.transaction.support.TransactionTemplate transaction;
    private final java.util.concurrent.atomic.AtomicBoolean scanning=new java.util.concurrent.atomic.AtomicBoolean();
    private UUID deviceCursor,workCursor;
    private final int staleMinutes;
    private final int offlineHighHours;
    private final int offlineCriticalHours;
    private final int severeSpeedKph;
    private volatile ScanHealth health = new ScanHealth(null, 0, 0, 0, "not_started");

    public FleetInsightEngine(FleetInsightRepository insights, DeviceRepository devices,
            TelemetryEventRepository telemetry, DeviceAlertRepository alerts, MaintenanceRepository maintenance,
            ObjectMapper mapper, @Value("${trackpro.ai.insights.stale-minutes:30}") int staleMinutes,
            @Value("${trackpro.ai.insights.offline-high-hours:6}") int offlineHighHours,
            @Value("${trackpro.ai.insights.offline-critical-hours:24}") int offlineCriticalHours,
            @Value("${trackpro.ai.insights.severe-speed-kph:120}") int severeSpeedKph,
            InsightScanSource source,com.trackpro.licensing.DeviceLicenceGate licences,
            com.trackpro.security.AccountTree accounts,org.springframework.transaction.PlatformTransactionManager manager) {
        this.insights=insights; this.devices=devices; this.telemetry=telemetry; this.alerts=alerts;
        this.maintenance=maintenance; this.mapper=mapper; this.staleMinutes=staleMinutes;
        this.source=source;this.licences=licences;this.accounts=accounts;
        this.transaction=new org.springframework.transaction.support.TransactionTemplate(manager);
        this.transaction.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transaction.setTimeout(30);
        this.offlineHighHours=offlineHighHours; this.offlineCriticalHours=offlineCriticalHours; this.severeSpeedKph=severeSpeedKph;
    }

    @Transactional
    public ScanResult scan(FleetToolRegistry.FleetScope scope) {
        if(scope.fleet().size()>1000)throw new com.trackpro.exception.BadRequestException("Select at most 1000 vehicles");
        int generated=0,resolved=0,duplicates=0;
        var ids=scope.fleet().stream().map(DeviceEntity::getId).distinct().toList();
        for(int offset=0;offset<ids.size();offset+=InsightScanSource.BATCH_SIZE){
            var result=scanDevices(ids.subList(offset,Math.min(offset+InsightScanSource.BATCH_SIZE,ids.size())));
            generated+=result.generated();resolved+=result.resolved();duplicates+=result.duplicatesSuppressed();
        }
        return new ScanResult(generated,resolved,duplicates);
    }

    @Scheduled(initialDelayString = "${trackpro.ai.insights.scan-initial-delay-ms:60000}",
            fixedDelayString = "${trackpro.ai.insights.scan-interval-ms:60000}")
    public void scheduledScan() {
        if(!scanning.compareAndSet(false,true))return;
        Instant started=Instant.now();int generated=0,resolved=0,duplicates=0;boolean continuing=false;
        try {
            for(boolean workOrders:List.of(false,true)){
                for(int batch=0;batch<20;batch++){
                    UUID cursor=workOrders?workCursor:deviceCursor;
                    var ids=source.next(cursor,workOrders);
                    if(ids.isEmpty()){if(workOrders)workCursor=null;else deviceCursor=null;break;}
                    var result=transaction.execute(status->workOrders?scanWorkOrders(ids):scanDevices(ids));
                    generated+=result.generated();resolved+=result.resolved();duplicates+=result.duplicatesSuppressed();
                    // Advance only after commit; failed batches retry from their previous cursor.
                    if(workOrders)workCursor=ids.get(ids.size()-1);else deviceCursor=ids.get(ids.size()-1);
                    if(ids.size()<InsightScanSource.BATCH_SIZE){if(workOrders)workCursor=null;else deviceCursor=null;break;}
                    if(batch==19)continuing=true;
                }
            }
            health=new ScanHealth(started,generated,resolved,duplicates,continuing?"continuing":"healthy");
        } catch(Exception error){
            health=new ScanHealth(started,generated,resolved,duplicates,"failed");
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("Insight batch failed; cursor retained ({})",error.getClass().getSimpleName());
        } finally {scanning.set(false);}
    }

    private Map<String,Set<UUID>> permissions(List<UUID> ids){
        var result=new HashMap<String,Set<UUID>>();
        for(String module:List.of("ai","control","fuel","video","maintenance"))result.put(module,licences.permitted(ids,module));
        return result;
    }
    private ScanResult scanDevices(List<UUID> ids){
        if(ids.isEmpty())return new ScanResult(0,0,0);
        source.lock(ids,false);
        var rights=permissions(ids);
        var fleet=devices.findDirectoryRows(ids).stream().filter(d->rights.get("ai").contains(d.getId()))
            .filter(d->!Set.of("fuel sensor","dashcam").contains(String.valueOf(d.getDeviceType()).trim().toLowerCase(java.util.Locale.ROOT))).toList();
        return detect(fleet,rights);
    }
    private static UUID organisation(DeviceEntity device){return device.getOrganisation()==null?null:device.getOrganisation().getId();}
    private static UUID owner(DeviceEntity device){return device.getOwner()==null?null:device.getOwner().getId();}
    private static String module(String category){return switch(category){case "FUEL"->"fuel";case "DRIVERS","VIDEO"->"video";case "MAINTENANCE","COMPLIANCE"->"maintenance";default->"control";};}

    private ScanResult detect(List<DeviceEntity> fleet,Map<String,Set<UUID>> rights) {
        Instant now=Instant.now(); Set<String> observed=new HashSet<>(); int generated=0, duplicates=0;
        if(fleet.isEmpty())return new ScanResult(0,0,0);
        var latestByDevice=new HashMap<UUID,TelemetryEvent>();
        for(var report:telemetry.findInsightLatestReports(fleet.stream().map(DeviceEntity::getId).toList()))latestByDevice.put(report.getDevice().getId(),report);
        for (DeviceEntity device : fleet) {
            UUID orgId=organisation(device),userId=owner(device);
            if(orgId==null&&userId==null)continue;
            TelemetryEvent latest=latestByDevice.get(device.getId());
            long minutes=latest==null?Long.MAX_VALUE:Math.max(0,Duration.between(latest.getReceivedAt(),now).toMinutes());
            if (rights.get("control").contains(device.getId()) && (latest==null || minutes>=staleMinutes)) {
                String severity=minutes>=offlineCriticalHours*60L?"CRITICAL":minutes>=offlineHighHours*60L?"HIGH":"MEDIUM";
                String type=minutes>=offlineHighHours*60L?"VEHICLE_OFFLINE":"STALE_GPS"; String key=type+":"+device.getId(); observed.add(key);
                boolean created=upsert(userId,orgId,key,type,"DEVICES",severity,device,"Tracker reporting interruption",
                        latest==null?device.getName()+" has never reported telemetry.":device.getName()+" has not reported for "+elapsed(minutes)+".",
                        "The latest telemetry timestamp is outside the configured reporting window.",
                        Map.of("minutesSinceReport",minutes==Long.MAX_VALUE?-1:minutes,"thresholdMinutes",staleMinutes),
                        "Check tracker power, GSM coverage, APN settings, and server connectivity.",now);
                if(created)generated++;else duplicates++;
            }
            if(rights.get("video").contains(device.getId()) && latest!=null && latest.getSpeedKph()!=null && latest.getSpeedKph()>=severeSpeedKph) {
                String key="SEVERE_SPEEDING:"+device.getId(); observed.add(key);
                if(upsert(userId,orgId,key,"SEVERE_SPEEDING","DRIVERS",latest.getSpeedKph()>=150?"CRITICAL":"HIGH",device,
                        "Severe speeding detected",device.getName()+" reported "+Math.round(latest.getSpeedKph())+" km/h.",
                        "The latest reported speed exceeds the configured severe-speed threshold.",
                        Map.of("current",latest.getSpeedKph(),"baseline",severeSpeedKph,"unit","km/h"),
                        "Review the event and contact the fleet supervisor or assigned driver.",now))generated++;else duplicates++;
            }
            if(rights.get("control").contains(device.getId()) && latest!=null && latest.getVoltageMv()!=null && latest.getVoltageMv()<11500) {
                String key="LOW_DEVICE_POWER:"+device.getId(); observed.add(key);
                if(upsert(userId,orgId,key,"LOW_DEVICE_POWER","DEVICES","HIGH",device,"Low tracker supply voltage",
                        device.getName()+" reported "+String.format("%.2f",latest.getVoltageMv()/1000d)+" V.",
                        "Reported external voltage is below the 11.5 V operational threshold.",Map.of("current",latest.getVoltageMv()/1000d,"baseline",11.5,"unit","V"),
                        "Inspect the vehicle battery, tracker wiring, and external power connection.",now))generated++;else duplicates++;
            }
            if(rights.get("control").contains(device.getId()) && latest!=null && latest.getGsmSignal()!=null && latest.getGsmSignal()<20) {
                String key="POOR_CONNECTIVITY:"+device.getId(); observed.add(key);
                if(upsert(userId,orgId,key,"POOR_TRACKER_CONNECTIVITY","DEVICES","MEDIUM",device,"Weak tracker GSM signal",
                        device.getName()+" reported GSM signal "+latest.getGsmSignal()+".","The latest GSM signal is below the configured healthy range.",
                        Map.of("current",latest.getGsmSignal(),"baseline",20,"unit","signal"),"Check coverage, SIM status, antenna placement, and mobile carrier availability.",now))generated++;else duplicates++;
            }
        }
        ScanResult alertResult=detectRecentAlerts(fleet,rights,now,observed);
        generated+=alertResult.generated();duplicates+=alertResult.duplicatesSuppressed();
        var scanned=new HashMap<UUID,DeviceEntity>();fleet.forEach(device->scanned.put(device.getId(),device));int resolved=0;
        var open=com.trackpro.service.FleetReadScope.bounded(insights.findEngineOpen(scanned.keySet(),PageRequest.of(0,10001)),10000);
        for(var insight:open){
            var device=scanned.get(insight.getEntityId());
            boolean owned=insight.getDedupeKey().startsWith("ALERT_")||Set.of("VEHICLE_OFFLINE","STALE_GPS","SEVERE_SPEEDING","LOW_DEVICE_POWER","POOR_TRACKER_CONNECTIVITY").contains(insight.getType());
            if(device!=null&&owned&&java.util.Objects.equals(insight.getOrganisationId(),organisation(device))
                    && (organisation(device)!=null||java.util.Objects.equals(insight.getUserId(),owner(device)))
                    && rights.get(module(insight.getCategory())).contains(device.getId())&&!observed.contains(insight.getDedupeKey())){
                insight.setStatus("RESOLVED");insight.setResolvedAt(now);insight.setUpdatedAt(now);resolved++;
            }
        }
        return new ScanResult(generated,resolved,duplicates);
    }

    private ScanResult scanWorkOrders(List<UUID> ids){
        source.lock(ids,true);var records=maintenance.findInsightRows(ids);
        var deviceIds=records.stream().map(MaintenanceRecord::getDevice).filter(java.util.Objects::nonNull).map(DeviceEntity::getId).distinct().toList();
        var rights=permissions(deviceIds);var active=new HashMap<UUID,Boolean>();
        Instant now=Instant.now();LocalDate today=now.atZone(java.time.ZoneOffset.UTC).toLocalDate();int generated=0,resolved=0,duplicates=0;
        for(var record:records){
            var device=record.getDevice();UUID orgId=record.getOrganisation()==null?null:record.getOrganisation().getId();
            UUID userId=record.getCreatedBy()==null?null:record.getCreatedBy().getId();
            if(orgId==null&&userId==null)continue;
            if(orgId!=null&&!active.computeIfAbsent(orgId,accounts::active))continue;
            if(device!=null&&(!java.util.Objects.equals(orgId,organisation(device))||!rights.get("ai").contains(device.getId())||!rights.get("maintenance").contains(device.getId())))continue;
            String key="MAINTENANCE_OVERDUE:"+record.getId();
            boolean due=record.getDueDate()!=null&&!record.getDueDate().isAfter(today)&&!Set.of("DONE","COMPLETED","CANCELLED").contains(String.valueOf(record.getStatus()).toUpperCase(java.util.Locale.ROOT));
            if(!due){var old=insights.findOpen(key,userId,orgId).orElse(null);if(old!=null){old.setStatus("RESOLVED");old.setResolvedAt(now);old.setUpdatedAt(now);resolved++;}continue;}
            String entity=device==null?record.getVehiclePlate():device.getName();if(entity==null||entity.isBlank())entity="Work order";
            UUID entityId=device==null?record.getId():device.getId();long days=java.time.temporal.ChronoUnit.DAYS.between(record.getDueDate(),today);
            if(upsert(userId,orgId,key,"MAINTENANCE_OVERDUE","MAINTENANCE",days>=30?"HIGH":"MEDIUM",entityId,entity,
                "Maintenance overdue",entity+" is overdue for "+record.getTask()+" by "+days+" day(s).",
                "The maintenance due date has passed and the task is not completed.",Map.of("current",days,"baseline",0,"unit","days overdue","entityType",device==null?"WORK_ORDER":"VEHICLE"),
                "Schedule inspection and update the maintenance record after completion.",now))generated++;else duplicates++;
        }
        return new ScanResult(generated,resolved,duplicates);
    }

    private ScanResult detectRecentAlerts(List<DeviceEntity> fleet,Map<String,Set<UUID>> rights, Instant now, Set<String> observed) {
        int generated=0,duplicates=0;var indexed=new HashMap<UUID,DeviceEntity>();fleet.forEach(device->indexed.put(device.getId(),device));
        for(var total:source.alerts(fleet.stream().map(DeviceEntity::getId).toList(),now.minus(Duration.ofHours(24)),now)){
            if(!isInsightAlert(total.type()))continue;
            var device=indexed.get(total.deviceId());String type=total.type().name(),category=alertCategory(type);
            if(device==null||!rights.get(module(category)).contains(device.getId()))continue;
            UUID orgId=organisation(device),userId=owner(device);if(orgId==null&&userId==null)continue;
            String key="ALERT_"+type+":"+device.getId();observed.add(key);String severity=total.severity();
            if("OVERSPEED".equals(type)&&total.count()>=3&&"MEDIUM".equals(severity))severity="HIGH";
            boolean created=upsert(userId,orgId,key,type,category,severity,device,alertTitle(type,total.count()),
                device.getName()+" recorded "+total.count()+" "+type.toLowerCase().replace('_',' ')+" event(s) in the last 24 hours.",
                "Generated from verified device alerts received by Smart Tracker.",
                Map.of("eventCount",total.count(),"windowHours",24,"latestAt",total.latest().toString()),alertRecommendation(type),now);
            if(created)generated++;else duplicates++;
        }
        return new ScanResult(generated,0,duplicates);
    }

    private boolean isInsightAlert(com.trackpro.alert.AlertType type) {
        return switch (type) {
            case OVERSPEED, HARSH_BRAKE, HARSH_ACCEL, HARSH_CORNERING, CRASH, IMPACT, GEOFENCE_ENTER,
                    GEOFENCE_EXIT, IDLE_EXCEEDED, UNEXPECTED_MOVEMENT, SOS, POWER_CUT, LOW_EXTERNAL_BATTERY,
                    LOW_INTERNAL_BATTERY, GPS_SIGNAL_LOSS, ANTENNA_CUT, DEVICE_OFFLINE, FUEL_DRAINAGE -> true;
            default -> false;
        };
    }

    private String alertCategory(String type) {
        if(type.startsWith("GEOFENCE"))return "GEOFENCES";
        if(type.contains("FUEL"))return "FUEL";
        if(type.equals("OVERSPEED")||type.startsWith("HARSH")||type.equals("IDLE_EXCEEDED"))return "DRIVERS";
        if(type.equals("CRASH")||type.equals("IMPACT")||type.equals("SOS"))return "ALERTS";
        return "DEVICES";
    }
    private String alertTitle(String type,long count) {
        return switch(type) {
            case "FUEL_DRAINAGE" -> "Possible fuel drainage detected";
            case "GEOFENCE_EXIT" -> "Geofence exit requires review";
            case "GEOFENCE_ENTER" -> "Geofence entry requires review";
            case "POWER_CUT" -> "Tracker external power disconnected";
            case "OVERSPEED" -> count>=3?"Repeated speeding detected":"Speeding event detected";
            case "IDLE_EXCEEDED" -> "Excessive idling detected";
            case "CRASH", "IMPACT" -> "Possible collision requires attention";
            case "SOS" -> "SOS alert requires immediate attention";
            default -> type.toLowerCase().replace('_',' ')+" detected";
        };
    }
    private String alertRecommendation(String type) {
        return switch(type) {
            case "FUEL_DRAINAGE" -> "Review the fuel history and inspect the vehicle and sensor before concluding theft.";
            case "GEOFENCE_ENTER", "GEOFENCE_EXIT" -> "Review the vehicle route, assigned zone, and operating schedule.";
            case "OVERSPEED", "HARSH_BRAKE", "HARSH_ACCEL", "HARSH_CORNERING" -> "Review driver event history and contact the fleet supervisor if the pattern continues.";
            case "CRASH", "IMPACT", "SOS" -> "Contact the driver immediately and follow the fleet emergency procedure.";
            case "POWER_CUT", "ANTENNA_CUT" -> "Inspect tracker wiring, antenna, and tamper status.";
            case "IDLE_EXCEEDED" -> "Review the trip and coach the driver on idling policy.";
            default -> "Review the source alert and verify the vehicle condition.";
        };
    }

    private boolean upsert(UUID userId,UUID orgId,String key,String type,String category,String severity,DeviceEntity device,
            String title,String summary,String reason,Map<String,Object> metric,String action,Instant now) {
        return upsert(userId,orgId,key,type,category,severity,device.getId(),device.getName(),title,summary,reason,metric,action,now);
    }
    private boolean upsert(UUID userId,UUID orgId,String key,String type,String category,String severity,UUID entityId,String entityName,
            String title,String summary,String reason,Map<String,Object> metric,String action,Instant now) {
        FleetInsight value=insights.findOpen(key,userId,orgId).orElse(null); boolean created=value==null;
        if(created){value=new FleetInsight();value.setUserId(userId);value.setOrganisationId(orgId);value.setDedupeKey(key);value.setFirstObservedAt(now);value.setStatus("ACTIVE");}
        value.setType(type);value.setCategory(category);value.setSeverity(severity);value.setTitle(title);value.setSummary(summary);value.setReason(reason);
        value.setEntityType(String.valueOf(metric.getOrDefault("entityType","VEHICLE")));value.setEntityId(entityId);value.setEntityName(entityName);value.setRecommendedAction(action);
        try{value.setMetricJson(mapper.writeValueAsString(metric));}catch(Exception ignored){value.setMetricJson("{}");}
        value.setLastObservedAt(now);value.setUpdatedAt(now);value.setExpiresAt(now.plus(Duration.ofDays(30)));insights.save(value);return created;
    }

    static String elapsed(long minutes){
        if(minutes<60)return minutes+(minutes==1?" minute":" minutes");
        long hours=minutes/60; if(hours<48)return hours+(hours==1?" hour":" hours");
        long days=hours/24; return days+" days";
    }

    public ScanHealth health(){return health;}
    public record ScanResult(int generated,int resolved,int duplicatesSuppressed){}
    public record ScanHealth(Instant lastScan,int generated,int resolved,int duplicatesSuppressed,String status){}
}
