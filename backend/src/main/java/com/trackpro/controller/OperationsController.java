package com.trackpro.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.FleetRecord;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.FleetRecordRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import com.trackpro.service.OperationsSchemas;
import jakarta.transaction.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/operations")
public class OperationsController {
    private final FleetRecordRepository records;
    private final UserRepository users;
    private final DeviceRepository devices;
    private final ObjectMapper mapper;
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.licensing.DeviceLicenceGate fuelLicences;
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.service.FuelMeasurementBoundary measurementBoundary;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher events;
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.repository.OrganisationRepository organisations;
    private void recordsChanged(){if(events!=null)events.publishEvent(new com.trackpro.service.FleetRecordsChanged());}
    public OperationsController(FleetRecordRepository records, UserRepository users, DeviceRepository devices, ObjectMapper mapper) {
        this.records=records;this.users=users;this.devices=devices;this.mapper=mapper;
    }
    public record Request(String name, JsonNode payload, Boolean active) {}
    public record Row(UUID id, String name, JsonNode payload, boolean active, UUID organisationId,
                      UUID deviceId, String vehiclePlate, String imei, Instant createdAt, Instant updatedAt) {}
    @GetMapping("/schema/{module}") public OperationsSchemas.Schema schema(@PathVariable String module) { CurrentUser.principal(); return definition(module); }

    @GetMapping("/{module}")
    public Page<Row> list(@PathVariable String module, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size, @RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="updatedAt,desc") String sort,
            @RequestParam(required=false) List<UUID> organisationId,
            @RequestParam(required=false) String status) {
        var schema=definition(module);var user=user();
        String[] sorting=sort.split(",");String key=sorting[0];
        boolean allowed=List.of("name","createdAt","updatedAt","vehiclePlate","imei").contains(key)
                || schema.fields().stream().anyMatch(field -> ("payload."+field.key()).equals(key))
                || schema.columns().stream().anyMatch(column -> column.key().equals(key));
        if(!allowed)throw new BadRequestException("Unknown sort column");
        String needle=search.trim().toLowerCase(java.util.Locale.ROOT);
        List<Row> result=accessible(user,schema.recordType()).stream()
                .filter(record -> organisationId==null || record.getOrganisation()!=null && organisationId.contains(record.getOrganisation().getId()))
                .map(this::dto).filter(row -> needle.isEmpty() || (row.name()+" "+row.vehiclePlate()+" "+row.imei()+" "+row.payload()).toLowerCase(java.util.Locale.ROOT).contains(needle))
                .filter(row -> status==null || status.isBlank() || row.payload().path("status").asText().equalsIgnoreCase(status))
                .sorted((a,b) -> {int compared=compare(value(a,key),value(b,key));return sorting.length>1&&"desc".equalsIgnoreCase(sorting[1])?-compared:compared;}).toList();
        int safeSize=Math.max(1,Math.min(size,100)),safePage=Math.max(0,page);
        int from=(int)Math.min(result.size(),(long)safePage*safeSize),to=Math.min(result.size(),from+safeSize);
        return new PageImpl<>(result.subList(from,to),PageRequest.of(safePage,safeSize),result.size());
    }
    @PostMapping("/{module}") @Transactional
    public Row create(@PathVariable String module,@RequestBody Request request) {
        requireWriter();var schema=definition(module);var user=user();
        if(schema.settings()&&!accessible(user,schema.recordType()).isEmpty())throw new BadRequestException("A defaults profile already exists. Edit it to save changes.");
        return save(schema,null,request,user);
    }
    @PutMapping("/{module}/{id}") @Transactional
    public Row update(@PathVariable String module,@PathVariable UUID id,@RequestBody Request request) {
        requireWriter();var schema=definition(module);var user=user();return save(schema,owned(schema,id,user),request,user);
    }
    @DeleteMapping("/{module}/{id}") @Transactional
    public void delete(@PathVariable String module,@PathVariable UUID id) {
        requireWriter();var schema=definition(module);var user=user();var row=owned(schema,id,user);
        if(schema.id().equals("roles")&&users.countByAccessProfileId(id)>0)throw new BadRequestException("Remove user assignments before deleting this role profile");
        if(schema.id().equals("calibration")) {
            var deviceId=readPayload(row).path("deviceId").asText("");
            // Only clear the sensor's live calibration while it is still in the caller's scope and in the record's account;
            // deleting an old account's profile must not wipe a transferred sensor's calibration for its new owner.
            if(!deviceId.isBlank())calibrationTarget(UUID.fromString(deviceId),user,row).ifPresent(device -> {fuelLicences.require(device.getId(),"fuel");Double oldCapacity=device.getTankCapacityLiters();String oldCurve=device.getFuelCalibrationJson();device.setFuelCalibrationJson(null);if(measurementBoundary!=null)measurementBoundary.changed(device,oldCapacity,oldCurve);devices.save(device);});
        }
        audit(user,"DELETE",schema,row);records.delete(row);recordsChanged();
    }
    @PostMapping("/{module}/import") @Transactional
    public List<Row> importRows(@PathVariable String module,@RequestBody List<Request> incoming) {
        requireWriter();var schema=definition(module);var user=user();
        if(schema.settings())throw new BadRequestException("Import is not available for defaults");
        if(incoming.isEmpty()||incoming.size()>500)throw new BadRequestException("Import between 1 and 500 rows at a time");
        var saved=new ArrayList<Row>();for(var request:incoming)saved.add(save(schema,null,request,user));return saved;
    }
    private Row save(OperationsSchemas.Schema schema,FleetRecord existing,Request request,UserEntity user) {
        if(request.name()==null||request.name().isBlank()||request.name().trim().length()>200)throw new BadRequestException(schema.nameLabel()+" is required (maximum 200 characters)");
        if(request.payload()==null||!request.payload().isObject()||request.payload().toString().length()>65536)throw new BadRequestException("A valid record payload is required");
        ObjectNode payload=mapper.createObjectNode();
        for(var field:schema.fields()) {
            JsonNode value=request.payload().get(field.key());
            boolean absent=value==null||value.isNull()||value.isTextual()&&value.asText().isBlank();
            if(absent){if(field.required())throw new BadRequestException(field.label()+" is required");continue;}
            switch(field.type()) {
                case "number" -> {if(!value.isNumber()||!Double.isFinite(value.asDouble())||value.asDouble()<field.min()||value.asDouble()>field.max())throw new BadRequestException(field.label()+" is outside its allowed range");}
                case "checkbox" -> {if(!value.isBoolean())throw new BadRequestException(field.label()+" must be true or false");}
                case "calibration" -> validateCalibration(value,request.payload());
                default -> {
                    if(!value.isTextual()||value.asText().length()>4000)throw new BadRequestException(field.label()+" must be text (maximum 4000 characters)");
                    if(field.type().equals("select")&&!field.options().contains(value.asText()))throw new BadRequestException("Choose a valid "+field.label().toLowerCase());
                    try {if(field.type().equals("date"))LocalDate.parse(value.asText());if(field.type().equals("datetime-local"))Instant.parse(value.asText());if(List.of("device","organisation").contains(field.type()))UUID.fromString(value.asText());}
                    catch(Exception invalid){throw new BadRequestException(field.label()+" is invalid");}
                }
            }
            payload.set(field.key(),value);
        }
        DeviceEntity device=null;
        OrganisationEntity policyOrganisation=null;
        if(schema.id().equals("roles")){
            if("NONE".equals(payload.path("controlAccess").asText())&&List.of("history","fuel","video","maintenance").stream().anyMatch(key->!"NONE".equals(payload.path(key+"Access").asText())))throw new BadRequestException("History, Fuel, Video and Maintenance need read access to the shared Control Center vehicle directory");
            if(List.of("VIEWER","DRIVER").contains(payload.path("baseRole").asText())&&com.trackpro.service.WorkspaceAccessService.MODULES.stream().anyMatch(key->"WRITE".equals(payload.path(key+"Access").asText())))throw new BadRequestException("Viewer and driver profiles allow read access only");
            if(existing!=null&&!readPayload(existing).path("baseRole").asText().equals(payload.path("baseRole").asText())&&users.countByAccessProfileId(existing.getId())>0)throw new BadRequestException("Remove user assignments before changing the base role");
        }
        if(schema.id().equals("modules")){
            if(!payload.path("controlEnabled").asBoolean()&&List.of("history","fuel","video","maintenance").stream().anyMatch(key->payload.path(key+"Enabled").asBoolean()))throw new BadRequestException("Enable Control Center for History, Fuel, Video or Maintenance");
            UUID orgId=UUID.fromString(payload.path("organisationId").asText());policyOrganisation=organisations.findById(orgId).orElseThrow(()->new NotFoundException("Account not found"));
            if(existing!=null&&(existing.getOrganisation()==null||!existing.getOrganisation().getId().equals(orgId)))throw new BadRequestException("A module policy stays linked to its account");
            for(var candidate:records.findByOrganisationIdAndRecordTypeOrderByUpdatedAtDesc(orgId,schema.recordType()))if(existing==null||!existing.getId().equals(candidate.getId()))throw new BadRequestException("This account already has a module policy. Edit the existing policy.");
            payload.put("accountName",policyOrganisation.getName());
        }
        if(payload.hasNonNull("deviceId")) {
            UUID deviceId=UUID.fromString(payload.get("deviceId").asText());
            device=root()?devices.findById(deviceId).orElseThrow(()->new NotFoundException("Device not found")):
                devices.findByIdAndOwnerOrOrganisation(deviceId,user.getId(),user.getOrganisation()==null?new UUID(0,0):user.getOrganisation().getId()).orElseThrow(()->new NotFoundException("Device not found"));
            if(schema.id().equals("calibration")&&measurementBoundary!=null){measurementBoundary.lock(device);if(!root()&&(device.getOrganisation()==null||user.getOrganisation()==null||!device.getOrganisation().getId().equals(user.getOrganisation().getId())))throw new NotFoundException("Device not found");}
            if(schema.id().equals("calibration")&&!"fuel sensor".equalsIgnoreCase(device.getDeviceType()))throw new BadRequestException("Choose a fuel sensor to calibrate");
            if(List.of("calibration","fuel-rules").contains(schema.id()))fuelLicences.require(deviceId,"fuel");
            if(List.of("camera-data","storage","video-rules").contains(schema.id())&&!"dashcam".equalsIgnoreCase(device.getDeviceType()))throw new BadRequestException("Choose a camera device");
        }
        if(List.of("fuel-rules","video-rules").contains(schema.id())) {
            if(existing!=null&&!readPayload(existing).path("deviceId").asText().equals(payload.path("deviceId").asText()))throw new BadRequestException("An alert rule stays linked to its device. Create a separate rule for another device.");
            if(!root()&&device.getOrganisation()!=null&&(user.getOrganisation()==null||!device.getOrganisation().getId().equals(user.getOrganisation().getId())))throw new NotFoundException("Device not found");
            if("fuel-rules".equals(schema.id())&&payload.path("windowMinutes").asDouble()!=Math.floor(payload.path("windowMinutes").asDouble()))throw new BadRequestException("Drop window must be a whole number of minutes");
            // Unassigned devices scope to their owner, so ingestion can find the same policy.
            if(device.getOrganisation()==null&&(device.getOwner()==null||!device.getOwner().getId().equals(user.getId())))throw new BadRequestException("Assign this device to an organisation before creating its alert rule");
            for(var candidate:records.findByRecordTypeOrderByUpdatedAtDesc(schema.recordType())){
                if(existing!=null&&existing.getId().equals(candidate.getId()))continue;
                if(readPayload(candidate).path("deviceId").asText().equals(payload.path("deviceId").asText()))throw new BadRequestException("This device already has an alert rule. Edit the existing rule.");
            }
        }
        if(schema.id().equals("sims")&&!request.name().replace(" ","").matches("\\+?[0-9]{7,20}"))throw new BadRequestException("Enter a valid SIM phone number");
        if(payload.has("iccid")&&!payload.path("iccid").asText().matches("[0-9]{8,24}"))throw new BadRequestException("ICCID must contain 8–24 digits");
        if(payload.has("cardLast4")&&!payload.path("cardLast4").asText().matches("[0-9]{4}"))throw new BadRequestException("Use only the card's last four digits");
        if(schema.id().equals("downtime")) {
            Instant start=Instant.parse(payload.path("startedAt").asText()),end=payload.has("endedAt")?Instant.parse(payload.path("endedAt").asText()):null;
            if("CLOSED".equals(payload.path("status").asText())&&end==null)throw new BadRequestException("Enter the end of the downtime before closing it");
            if(end!=null&&end.isBefore(start))throw new BadRequestException("Downtime must end after it starts");
        }
        if(schema.id().equals("calibration")) {
            for(var record:accessible(user,schema.recordType())) {
                if(existing!=null&&existing.getId().equals(record.getId()))continue;
                if(readPayload(record).path("deviceId").asText().equals(payload.path("deviceId").asText()))throw new BadRequestException("This sensor already has a calibration profile. Edit the existing profile.");
            }
            payload.put("pointCount",payload.path("points").size());
            if(payload.path("measurementRange").asDouble()!=Math.floor(payload.path("measurementRange").asDouble()))throw new BadRequestException("Sensor raw range must be a whole number");
            var curve=mapper.createArrayNode();
            payload.path("points").forEach(point -> curve.add(mapper.createObjectNode().put("level",point.get(0).asDouble()).put("liters",point.get(1).asDouble())));
            Double oldCapacity=device.getTankCapacityLiters();String oldCurve=device.getFuelCalibrationJson();
            device.setFuelCalibrationJson(curve.toString());device.setTankCapacityLiters(payload.path("tankCapacityLiters").asDouble());device.setFuelMeasurementRange(payload.path("measurementRange").asInt());
            if(measurementBoundary!=null)measurementBoundary.changed(device,oldCapacity,oldCurve);devices.save(device);
        }
        FleetRecord record=existing==null?new FleetRecord():existing;
        if(existing==null){record.setCreatedBy(user);record.setOrganisation(root()&&device!=null?device.getOrganisation():user.getOrganisation());record.setRecordType(schema.recordType());}
        if(policyOrganisation!=null)record.setOrganisation(policyOrganisation);
        record.setName(request.name().trim());record.setPayload(payload.toString());record.setActive(request.active()==null||request.active());
        record=records.saveAndFlush(record);audit(user,existing==null?"CREATE":"UPDATE",schema,record);recordsChanged();return dto(record);
    }
    public static void validateCalibration(JsonNode points,JsonNode payload) {
        if(!points.isArray()||points.size()<2||points.size()>256)throw new BadRequestException("Calibration requires 2–256 raw/volume points");
        double previousRaw=-1,previousLitres=-1,capacity=payload.path("tankCapacityLiters").asDouble(-1),range=payload.path("measurementRange").asDouble(-1);
        for(var point:points){if(!point.isArray()||point.size()!=2||!point.get(0).isNumber()||!point.get(1).isNumber())throw new BadRequestException("Each calibration point must contain raw level and litres");
            double raw=point.get(0).asDouble(),litres=point.get(1).asDouble();
            if(!Double.isFinite(raw)||!Double.isFinite(litres)||raw<=previousRaw||litres<previousLitres||raw<0||raw>range||litres<0||litres>capacity)throw new BadRequestException("Calibration points must increase within the sensor range and tank capacity");
            previousRaw=raw;previousLitres=litres;}
    }
    private OperationsSchemas.Schema definition(String module){var value=OperationsSchemas.ALL.get(module);if(value==null)throw new NotFoundException("Module not found");if(List.of("roles","modules").contains(module)&&!root())throw new AccessDeniedException("Root administrator access required");return value;}
    private UserEntity user(){return users.findById(CurrentUser.userId()).orElseThrow(()->new NotFoundException("User not found"));}
    private java.util.Optional<DeviceEntity> calibrationTarget(UUID deviceId,UserEntity user,FleetRecord record){
        UUID account=user.getOrganisation()==null?null:user.getOrganisation().getId();
        var device=root()?devices.findById(deviceId):devices.findByIdAndOwnerOrOrganisation(deviceId,user.getId(),account==null?new UUID(0,0):account);
        return device.filter(candidate->root()||candidate.getOrganisation()==null||candidate.getOrganisation().getId().equals(account))
                .filter(candidate->record.getOrganisation()==null?candidate.getOrganisation()==null:candidate.getOrganisation()!=null&&candidate.getOrganisation().getId().equals(record.getOrganisation().getId()));
    }
    private boolean root(){return CurrentUser.principal().roles().contains("SUPER_ADMIN");}
    private void requireWriter(){if(CurrentUser.principal().roles().stream().noneMatch(List.of("SUPER_ADMIN","ADMIN","FLEET_MANAGER")::contains))throw new AccessDeniedException("Your role cannot change operational records");}
    private List<FleetRecord> accessible(UserEntity user,String type){return root()&&!type.equals("OPS_MAINT_DEFAULTS")?records.findByRecordTypeOrderByUpdatedAtDesc(type):user.getOrganisation()==null?records.findByOrganisationIsNullAndCreatedByIdAndRecordTypeOrderByUpdatedAtDesc(user.getId(),type):records.findByOrganisationIdAndRecordTypeOrderByUpdatedAtDesc(user.getOrganisation().getId(),type);}
    private FleetRecord owned(OperationsSchemas.Schema schema,UUID id,UserEntity user){var record=records.findById(id).orElseThrow(()->new NotFoundException("Record not found"));boolean allowed=root()||record.getOrganisation()!=null&&user.getOrganisation()!=null&&record.getOrganisation().getId().equals(user.getOrganisation().getId())||record.getOrganisation()==null&&record.getCreatedBy().getId().equals(user.getId());if(!allowed||!record.getRecordType().equals(schema.recordType()))throw new NotFoundException("Record not found");return record;}
    private JsonNode readPayload(FleetRecord record){try{return mapper.readTree(record.getPayload());}catch(Exception bad){throw new IllegalStateException("Record data could not be read",bad);}}
    private Row dto(FleetRecord record){var payload=readPayload(record).deepCopy();UUID deviceId=null;DeviceEntity device=null;if(payload.hasNonNull("deviceId")){deviceId=UUID.fromString(payload.path("deviceId").asText());device=devices.findById(deviceId).orElse(null);}
        if(record.getRecordType().equals("OPS_CALIBRATION")&&device!=null&&payload instanceof ObjectNode calibration){
            calibration.put("tankCapacityLiters",device.getTankCapacityLiters());
            calibration.put("measurementRange",device.getFuelMeasurementRange());
            var points=mapper.createArrayNode();
            try{if(device.getFuelCalibrationJson()!=null)for(var point:mapper.readTree(device.getFuelCalibrationJson()))points.add(mapper.createArrayNode().add(point.path("level").asDouble()).add(point.path("liters").asDouble()));}catch(com.fasterxml.jackson.core.JsonProcessingException invalid){throw new IllegalStateException("Saved calibration cannot be read",invalid);}
            calibration.set("points",points);calibration.put("pointCount",points.size());
        }
        if(record.getRecordType().equals("OPS_DOWNTIME")){var end=payload.hasNonNull("endedAt")?Instant.parse(payload.path("endedAt").asText()):Instant.now();((ObjectNode)payload).put("durationHours",Math.max(0,Duration.between(Instant.parse(payload.path("startedAt").asText()),end).toMinutes())/60d);}
        return new Row(record.getId(),record.getName(),payload,record.isActive(),record.getOrganisation()==null?null:record.getOrganisation().getId(),deviceId,device==null?null:device.getVehiclePlate(),device==null?null:device.getImei(),record.getCreatedAt(),record.getUpdatedAt());}
    private Object value(Row row,String key){if(key.startsWith("payload.")){var value=row.payload().path(key.substring(8));return value.isNumber()?value.asDouble():value.asText("");}return switch(key){case "name"->row.name();case "vehiclePlate"->row.vehiclePlate();case "imei"->row.imei();case "createdAt"->row.createdAt();default->row.updatedAt();};}
    private int compare(Object a,Object b){if(a==null)return b==null?0:-1;if(b==null)return 1;if(a instanceof Number x&&b instanceof Number y)return Double.compare(x.doubleValue(),y.doubleValue());return a.toString().compareToIgnoreCase(b.toString());}
    private void audit(UserEntity user,String action,OperationsSchemas.Schema schema,FleetRecord record){var audit=new FleetRecord();audit.setRecordType("AUDIT");String name=action+" "+schema.id()+" "+record.getName();audit.setName(name.substring(0,Math.min(200,name.length())));audit.setCreatedBy(user);audit.setOrganisation(record.getOrganisation());audit.setPayload(mapper.valueToTree(Map.of("action",action,"resourceType",schema.id(),"resourceId",record.getId().toString(),"userId",user.getId().toString())).toString());records.save(audit);}
}
