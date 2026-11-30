package com.trackpro.controller;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import com.trackpro.exception.*;
import com.trackpro.service.DeviceDirectoryService;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;

@RestController @RequestMapping("/api/v1/operations/sims/inventory")
public class SimInventoryController {
    private final NamedParameterJdbcTemplate jdbc; private final DeviceScope scopes; private final DeviceDirectoryService directory;
    private final DeviceRepository devices; private final FleetRecordRepository records; private final UserRepository users; private final ObjectMapper mapper;
    public SimInventoryController(NamedParameterJdbcTemplate jdbc,DeviceScope scopes,DeviceDirectoryService directory,DeviceRepository devices,FleetRecordRepository records,UserRepository users,ObjectMapper mapper){this.jdbc=jdbc;this.scopes=scopes;this.directory=directory;this.devices=devices;this.records=records;this.users=users;this.mapper=mapper;}
    public record Sim(String id,String source,UUID sourceId,String number,String carrier,String iccid,UUID deviceId,String vehicle,String imei,String status,Instant lastSeen,UUID organisationId,boolean duplicate,boolean invalidCarrier,com.fasterxml.jackson.databind.JsonNode details) {
        public Sim(String id,String source,UUID sourceId,String number,String carrier,String iccid,UUID deviceId,String vehicle,String imei,String status,Instant lastSeen,UUID organisationId,boolean duplicate,boolean invalidCarrier){this(id,source,sourceId,number,carrier,iccid,deviceId,vehicle,imei,status,lastSeen,organisationId,duplicate,invalidCarrier,null);}
    }
    @GetMapping @Transactional
    public List<Sim> list(@RequestParam(required=false)List<UUID> organisationId) {
        var scope=scopes.resolve(organisationId);var rows=new ArrayList<Sim>();
        // A SIM fitted in a registered tracker is in service (ACTIVE) unless its inventory record says otherwise;
        // tracker connectivity is a separate fact, shown from last_seen.
        rows.addAll(jdbc.query("SELECT d.id,coalesce(nullif(d.sim_number,''),d.sim_card) AS sim_number,d.sim_iccid,d.mobile_carrier,d.vehicle_plate,d.name,d.imei,d.status,d.organisation_id,(SELECT max(t.event_time) FROM telemetry_events t WHERE t.device_id=d.id AND (d.data_visible_from IS NULL OR t.event_time>=d.data_visible_from)) AS last_seen FROM devices d WHERE "+DeviceScope.predicate()+" AND coalesce(nullif(d.sim_number,''),d.sim_card) IS NOT NULL AND trim(coalesce(nullif(d.sim_number,''),d.sim_card))<>''",scope.parameters(),(r,i)->new Sim("device:"+r.getObject("id"),"device",r.getObject("id",UUID.class),r.getString("sim_number"),r.getString("mobile_carrier"),r.getString("sim_iccid"),r.getObject("id",UUID.class),r.getString("vehicle_plate")==null?r.getString("name"):r.getString("vehicle_plate"),r.getString("imei"),"ACTIVE",r.getTimestamp("last_seen")==null?null:r.getTimestamp("last_seen").toInstant(),r.getObject("organisation_id",UUID.class),false,false)));
        var inventory=scope.global()?records.findByRecordTypeOrderByUpdatedAtDesc("OPS_SIM_CARD"):scope.accounts().isEmpty()?List.<FleetRecord>of():records.findByOrganisationIdInAndRecordTypeOrderByUpdatedAtDesc(scope.accounts(),"OPS_SIM_CARD");
        for(var record:inventory) {
            var payload=payload(record); UUID deviceId=payload.hasNonNull("deviceId")?UUID.fromString(payload.path("deviceId").asText()):null;
            // A linked inventory record supplies serial/plan details for the device's SIM, not a second physical SIM.
            int match=-1;for(int i=0;i<rows.size();i++)if(Objects.equals(rows.get(i).deviceId(),deviceId)&&normal(rows.get(i).number()).equals(normal(record.getName()))){match=i;break;}
            if(match>=0){var row=rows.get(match);rows.set(match,new Sim(row.id(),row.source(),row.sourceId(),row.number(),row.carrier(),payload.path("iccid").asText(null),row.deviceId(),row.vehicle(),row.imei(),payload.path("status").asText(row.status()),row.lastSeen(),row.organisationId(),false,false,payload));continue;}
            if(deviceId!=null)continue; // Stale or foreign links never expose a device's details.
            rows.add(new Sim("record:"+record.getId(),"record",record.getId(),record.getName(),payload.path("carrier").asText(null),payload.path("iccid").asText(null),null,null,null,payload.path("status").asText(record.isActive()?"ACTIVE":"INACTIVE"),null,record.getOrganisation()==null?null:record.getOrganisation().getId(),false,false,payload));
        }
        var counts=new HashMap<String,Integer>();rows.forEach(row->counts.merge(normal(row.number()),1,Integer::sum));
        return rows.stream().map(row->new Sim(row.id(),row.source(),row.sourceId(),row.number(),row.carrier(),row.iccid(),row.deviceId(),row.vehicle(),row.imei(),row.status(),row.lastSeen(),row.organisationId(),counts.getOrDefault(normal(row.number()),0)>1,row.carrier()!=null&&row.carrier().matches(".*[^\\s]+@[^\\s]+\\.[^\\s]+.*"),row.details())).sorted(Comparator.comparing(Sim::number)).toList();
    }
    @GetMapping("/summary") @Transactional
    public Map<String,Long> summary(@RequestParam(required=false)List<UUID> organisationId) {
        var rows=list(organisationId);var counts=new LinkedHashMap<String,Long>();
        counts.put("total",(long)rows.size());
        for(String status:List.of("active","inactive","expired"))counts.put(status,rows.stream().filter(row->status.equalsIgnoreCase(row.status())).count());
        counts.put("duplicates",rows.stream().filter(Sim::duplicate).count());counts.put("carrier",rows.stream().filter(Sim::invalidCarrier).count());
        return counts;
    }
    public record Edit(@NotBlank @Size(max=20) @Pattern(regexp="\\+?[0-9 ()-]{7,20}")String number,@NotBlank @Size(max=64)String carrier,@Pattern(regexp="[0-9]{8,24}")String iccid,UUID organisationId,UUID deviceId,@Pattern(regexp="(?i)active|inactive|expired")String status,@Size(max=120)String dataPlan,@DecimalMin("0")Double dataUsedMb,java.time.LocalDate planExpiry,@Size(max=120)String apn) {
        public Edit(String number,String carrier,String iccid){this(number,carrier,iccid,null,null,null,null,null,null,null);}
    }
    private com.fasterxml.jackson.databind.node.ObjectNode simPayload(Edit request,com.fasterxml.jackson.databind.node.ObjectNode payload){
        payload.put("carrier",request.carrier().trim()).put("iccid",request.iccid());
        if(request.status()!=null)payload.put("status",request.status().toUpperCase(java.util.Locale.ROOT));
        if(request.dataPlan()!=null)payload.put("dataPlan",request.dataPlan());
        if(request.dataUsedMb()!=null)payload.put("dataUsedMb",request.dataUsedMb());
        if(request.planExpiry()!=null)payload.put("planExpiry",request.planExpiry().toString());
        if(request.apn()!=null)payload.put("apn",request.apn());
        return payload;
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) @Transactional
    public Map<String,UUID> create(@Valid @RequestBody Edit request) {
        var user=users.findById(CurrentUser.userId()).orElseThrow(()->new NotFoundException("User not found"));
        UUID account=request.organisationId()!=null?request.organisationId():user.getOrganisation()==null?null:user.getOrganisation().getId();
        if(account==null)throw new BadRequestException("Choose an account before adding a SIM");
        directory.requireAccount(account,PlatformCapability.DEVICE_MANAGE);
        var record=new FleetRecord();record.setRecordType("OPS_SIM_CARD");var org=new OrganisationEntity();org.setId(account);record.setOrganisation(org);record.setCreatedBy(user);record.setName(request.number().trim());
        var payload=simPayload(request,mapper.createObjectNode().put("status","INACTIVE"));
        if(request.deviceId()!=null){var device=directory.require(request.deviceId(),PlatformCapability.DEVICE_MANAGE);if(!account.equals(device.getOrganisation().getId()))throw new BadRequestException("SIM and device must belong to the same account");String existing=device.getSimNumber()!=null?device.getSimNumber():device.getSimCard();if(existing!=null&&!existing.isBlank()&&!normal(existing).equals(normal(request.number())))throw new BadRequestException("Unlink the device’s current SIM before linking another");device.setSimNumber(request.number().trim());device.setMobileCarrier(request.carrier());device.setSimIccid(request.iccid());if(request.apn()!=null)device.setSimApn(request.apn());devices.save(device);payload.put("deviceId",device.getId().toString());}
        record.setPayload(payload.toString());return Map.of("id",records.saveAndFlush(record).getId());
    }
    @PutMapping("/{source}/{id}") @Transactional
    public void edit(@PathVariable String source,@PathVariable UUID id,@Valid @RequestBody Edit request) {
        if(source.equals("device")){
            var device=directory.require(id,PlatformCapability.DEVICE_MANAGE);var metadata=linked(device);
            if(metadata!=null||request.iccid()!=null||request.status()!=null||request.dataPlan()!=null||request.apn()!=null){
                if(metadata==null)metadata=metadata(device);
                var payload=simPayload(request,(com.fasterxml.jackson.databind.node.ObjectNode)payload(metadata).deepCopy());payload.put("deviceId",id.toString());
                metadata.setName(request.number().trim());metadata.setPayload(payload.toString());records.save(metadata);
            }
            device.setSimNumber(request.number().trim());device.setSimIccid(request.iccid());device.setMobileCarrier(request.carrier().trim());if(request.apn()!=null)device.setSimApn(request.apn());devices.saveAndFlush(device);
        }
        else {var record=record(source,id);var payload=simPayload(request,(com.fasterxml.jackson.databind.node.ObjectNode)payload(record).deepCopy());record.setName(request.number().trim());record.setPayload(payload.toString());records.saveAndFlush(record);}
    }
    @PostMapping("/{source}/{id}/unlink") @Transactional
    public void unlink(@PathVariable String source,@PathVariable UUID id) {
        if(!source.equals("device"))throw new BadRequestException("This SIM is already unlinked");
        var device=directory.require(id,PlatformCapability.DEVICE_MANAGE);
        if(device.getSimNumber()==null||device.getSimNumber().isBlank())device.setSimNumber(device.getSimCard());
        if(device.getSimNumber()==null||device.getSimNumber().isBlank())throw new BadRequestException("This device has no linked SIM");
        var record=linked(device);if(record==null)record=metadata(device);
        var payload=(com.fasterxml.jackson.databind.node.ObjectNode)payload(record).deepCopy();payload.remove("deviceId");payload.put("carrier",device.getMobileCarrier()).put("iccid",device.getSimIccid()).put("status","INACTIVE");record.setPayload(payload.toString());records.save(record);device.setSimNumber(null);device.setSimCard(null);device.setSimIccid(null);device.setMobileCarrier(null);devices.saveAndFlush(device);
    }
    @DeleteMapping("/{source}/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void delete(@PathVariable String source,@PathVariable UUID id) {
        if(source.equals("device")){var device=directory.require(id,PlatformCapability.DEVICE_MANAGE);var metadata=linked(device);if(metadata!=null)records.delete(metadata);device.setSimNumber(null);device.setSimCard(null);device.setSimIccid(null);device.setMobileCarrier(null);devices.saveAndFlush(device);}
        else records.delete(record(source,id));
    }
    private FleetRecord record(String source,UUID id){if(!source.equals("record"))throw new NotFoundException("SIM not found");var record=records.findById(id).filter(row->row.getRecordType().equals("OPS_SIM_CARD")&&row.getOrganisation()!=null).orElseThrow(()->new NotFoundException("SIM not found"));scopes.resolve(List.of(record.getOrganisation().getId()),PlatformCapability.DEVICE_MANAGE);return record;}
    private FleetRecord linked(DeviceEntity device){return records.findByOrganisationIdAndRecordTypeOrderByUpdatedAtDesc(device.getOrganisation().getId(),"OPS_SIM_CARD").stream().filter(row->device.getId().toString().equals(payload(row).path("deviceId").asText())&&normal(row.getName()).equals(normal(device.getSimNumber()))).findFirst().orElse(null);}
    private FleetRecord metadata(DeviceEntity device){var record=new FleetRecord();record.setRecordType("OPS_SIM_CARD");record.setName(device.getSimNumber());record.setOrganisation(device.getOrganisation());record.setCreatedBy(users.findById(CurrentUser.userId()).orElseThrow());record.setPayload(mapper.createObjectNode().put("carrier",device.getMobileCarrier()).put("deviceId",device.getId().toString()).put("status","ACTIVE").toString());return record;}
    private com.fasterxml.jackson.databind.JsonNode payload(FleetRecord record){try{return mapper.readTree(record.getPayload());}catch(Exception ex){throw new IllegalStateException("SIM record could not be read",ex);}}
    private static String normal(String number){return number==null?"":number.replaceAll("[^0-9]","");}
}
