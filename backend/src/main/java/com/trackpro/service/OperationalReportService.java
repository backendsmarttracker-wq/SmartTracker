package com.trackpro.service;

import com.trackpro.exception.NotFoundException;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.*;
import com.trackpro.security.CurrentUser;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import static com.trackpro.service.FuelReportService.*;

@Service
public class OperationalReportService {
    private final FleetReadScope scope;
    private final UserRepository users;
    private final DashcamEventRepository events;
    private final MaintenanceRepository maintenance;
    private final SmsAuditLogRepository sms;
    private final MaintenanceWorkspaceService workOrders;
    public OperationalReportService(FleetReadScope scope,UserRepository users,DashcamEventRepository events,MaintenanceRepository maintenance,SmsAuditLogRepository sms,MaintenanceWorkspaceService workOrders){
        this.scope=scope;this.users=users;this.events=events;this.maintenance=maintenance;this.sms=sms;this.workOrders=workOrders;
    }
    private static Column c(String key,String label){return new Column(key,label,false);}
    private static Column n(String key,String label){return new Column(key,label,true);}
    public static Definition definition(String kind){return switch(kind){
        case "video-events" -> new Definition(kind,"Video event report","Recorded camera events within the selected period. Clip availability reflects the received event record.",List.of(c("vehiclePlate","Vehicle"),c("camera","Camera"),c("time","Date and time"),c("eventType","Event"),c("status","Severity"),c("clipStatus","Clip"),n("speedKph","Speed (km/h)")));
        case "video-analytics" -> new Definition(kind,"Video analytics","Counts use received camera events; missing footage does not imply that an event did not occur.",List.of(c("vehiclePlate","Vehicle"),c("camera","Camera"),n("eventCount","Events"),n("criticalCount","Critical"),n("availableClips","Clips received"),n("pendingClips","Clips pending")));
        case "maintenance-history" -> new Definition(kind,"Maintenance report","Work orders created in the selected period, with their current completion status and recorded cost.",List.of(c("vehiclePlate","Vehicle"),c("task","Task"),c("time","Created"),c("dueDate","Due date"),c("completedAt","Completed"),c("status","Status"),n("cost","Cost (NGN)")));
        case "maintenance-due" -> new Definition(kind,"Maintenance attention","Open work orders due by the end of the selected period, including earlier overdue work. Completed and cancelled orders are excluded. Dates use Africa/Lagos.",List.of(c("vehiclePlate","Vehicle"),c("task","Task"),c("dueDate","Due date"),n("daysUntilDue","Days until due"),c("status","Attention"),c("workOrderStatus","Work order status"),n("cost","Cost (NGN)")));
        case "sms-delivery" -> new Definition(kind,"SMS report","Device-linked messages within your fleet scope. Unlinked platform messages are visible only to root in All tenants.",List.of(c("vehiclePlate","Vehicle"),c("imei","IMEI"),c("time","Sent"),c("direction","Direction"),c("recipient","Recipient"),c("status","Status"),c("deliveredAt","Delivered")));
        default -> throw new NotFoundException("Report not found");
    };}
    @org.springframework.transaction.annotation.Transactional(readOnly=true)
    public List<Map<String,Object>> rows(String kind,Instant from,Instant to,List<UUID> orgIds){
        definition(kind);validatePeriod(from,to);
        if(kind.equals("maintenance-history")||kind.equals("maintenance-due")){
            boolean attention=kind.equals("maintenance-due");var today=java.time.LocalDate.now(java.time.ZoneId.of("Africa/Lagos"));
            return workOrders.report(from,to,orgIds,attention).stream().map(record->{var row=new LinkedHashMap<String,Object>();
                row.put("id",record.id());row.put("deviceId",record.deviceId());row.put("organisationId",record.organisationId());row.put("vehiclePlate",record.vehiclePlate());row.put("task",record.task());row.put("time",record.createdAt());row.put("dueDate",record.dueDate());row.put("completedAt",record.completedAt());row.put("status",record.status());row.put("cost",record.cost());
                if(attention){long days=java.time.temporal.ChronoUnit.DAYS.between(today,record.dueDate());row.put("workOrderStatus",record.status());row.put("daysUntilDue",days);row.put("status",days<0?"OVERDUE":days==0?"DUE_TODAY":"UPCOMING");}
                return (Map<String,Object>)row;}).toList();
        }
        var user=users.findById(CurrentUser.userId()).orElseThrow(()->new NotFoundException("User not found"));
        boolean root=CurrentUser.principal().roles().contains("SUPER_ADMIN");
        var scoped=scope.devices(orgIds,kind.startsWith("video-")?"video":"reports",kind.startsWith("video-")?"cameras":"all");
        if(kind.equals("sms-delivery")){
            var byImei=new HashMap<String,DeviceEntity>();scoped.stream().filter(device->device.getImei()!=null).forEach(device->byImei.put(device.getImei(),device));
            if(byImei.isEmpty()&&!(root&&orgIds==null))return List.of();
            var messages=FleetReadScope.bounded(sms.findForReport(byImei.isEmpty()?List.of("__no_device__"):new ArrayList<>(byImei.keySet()),root&&orgIds==null,from,to,org.springframework.data.domain.PageRequest.of(0,10001)),10000);
            return messages.stream().map(message->{var device=byImei.get(message.getRelatedImei());var row=device==null?new LinkedHashMap<String,Object>():base(device);row.put("id",message.getId());row.put("imei",message.getRelatedImei());row.put("time",message.getSentAt());row.put("direction",message.getDirection());row.put("recipient",message.getToNumber());row.put("status",message.getStatus());row.put("deliveredAt",message.getDeliveredAt());return (Map<String,Object>)row;}).toList();
        }
        var cameras=scoped.stream().filter(device->"dashcam".equalsIgnoreCase(device.getDeviceType())).toList();
        if(cameras.isEmpty())return List.of();
        var byId=new HashMap<UUID,DeviceEntity>();cameras.forEach(camera->byId.put(camera.getId(),camera));
        if(kind.equals("video-analytics"))return events.reportAnalytics(new ArrayList<>(byId.keySet()),from,to).stream().map(total->{var row=base(byId.get(total.getDeviceId()));row.put("camera",byId.get(total.getDeviceId()).getName());row.put("eventCount",total.getEventCount());row.put("criticalCount",total.getCriticalCount());row.put("availableClips",total.getAvailableClips());row.put("pendingClips",total.getPendingClips());return row;}).toList();
        var rows=FleetReadScope.bounded(events.reportEvents(cameras.stream().map(DeviceEntity::getId).toList(),from,to,org.springframework.data.domain.PageRequest.of(0,10001)),10000);
        return rows.stream().map(event->{var row=base(event.getDevice());row.put("id",event.getId());row.put("time",event.getEventTime());row.put("camera",event.getDevice().getName());row.put("eventType",event.getEventType());row.put("status",event.getSeverity());row.put("clipStatus",event.getClipUrl()==null||event.getClipUrl().isBlank()?"Pending":"Received");row.put("speedKph",event.getSpeedKph());return row;}).toList();
    }
    private static void increment(Map<String,Object> row,String key){row.put(key,((Number)row.get(key)).intValue()+1);}
    private static String plate(DeviceEntity device){return device.getVehiclePlate()==null?device.getName():device.getVehiclePlate();}
    private static Map<String,Object> base(DeviceEntity device){var vehicle=device.getGatewayDevice()==null?device:device.getGatewayDevice();var row=new LinkedHashMap<String,Object>();row.put("id",device.getId());row.put("deviceId",vehicle.getId());row.put("vehiclePlate",plate(vehicle));row.put("imei",device.getImei());return row;}
}
