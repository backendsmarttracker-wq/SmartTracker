package com.trackpro.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.config.DashcamStreamingProperties;
import com.trackpro.exception.BadRequestException;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.security.*;
import com.trackpro.service.DeviceDirectoryService;
import com.trackpro.service.FleetCapacity;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

@Service
public class TrackingGatewayService {
    public record Protocol(String id,String label,int port,String transport){}
    private List<Protocol> protocols=List.of();
    @org.springframework.beans.factory.annotation.Value("${trackpro.gateway.protocols:gt06:5123:TCP,teltonika:5127:TCP,gl200:5004:TCP,jt808:5015:TCP}")
    public void configuredProtocols(String manifest){
        var parsed=new ArrayList<Protocol>();var ids=new HashSet<String>();
        for(String entry:manifest.split(",")){
            String[] parts=entry.trim().split(":");
            if(parts.length!=3||!parts[0].matches("[a-z][a-z0-9]{1,23}")||!parts[1].matches("[0-9]{1,5}")||!Set.of("TCP","UDP").contains(parts[2])||!ids.add(parts[0]))throw new IllegalStateException("Invalid gateway protocol manifest");
            int port=Integer.parseInt(parts[1]);if(port<1024||port>65535)throw new IllegalStateException("Invalid gateway protocol port");
            String label=switch(parts[0]){case "gt06"->"GT06 / Concox";case "teltonika"->"Teltonika Codec 8 / 8E";case "gl200"->"Queclink @Track";case "jt808"->"JT/T 808";default->parts[0];};
            parsed.add(new Protocol(parts[0],label,port,parts[2]));
        }
        protocols=List.copyOf(parsed);
    }
    public Map<String,Object> catalogue(){return Map.of("available",history.enabled(),"protocols",protocols);}
    public boolean supportsNewDevice(String protocol){return history.enabled()&&protocols.stream().anyMatch(item->item.id().equals(protocol));}
    private final DeviceDirectoryService directory;private final DeviceRepository devices;private final JdbcTemplate jdbc;
    private final DeviceLicenceGate licences;private final GatewayHistoryReader history;private final ObjectMapper mapper;
    private final RestClient client;private final FleetCapacity capacity;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entities;
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.service.FuelMeasurementBoundary measurementBoundary;
    public TrackingGatewayService(DeviceDirectoryService directory,DeviceRepository devices,JdbcTemplate jdbc,
            DeviceLicenceGate licences,GatewayHistoryReader history,ObjectMapper mapper,DashcamStreamingProperties props,FleetCapacity capacity){
        this.directory=directory;this.devices=devices;this.jdbc=jdbc;this.licences=licences;this.history=history;this.mapper=mapper;this.capacity=capacity;
        var factory=new SimpleClientHttpRequestFactory();factory.setConnectTimeout(3000);factory.setReadTimeout(5000);
        client=RestClient.builder().messageConverters(list->list.add(0,new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter())).baseUrl(props.baseUrl()).requestFactory(factory)
            .defaultHeaders(h->h.setBasicAuth(props.username()==null?"":props.username(),props.password()==null?"":props.password())).build();
    }
    public Map<String,Object> status(UUID id){
        directory.require(id,PlatformCapability.DEVICE_READ);
        var result=new LinkedHashMap<String,Object>();result.put("available",history.enabled());result.put("protocols",protocols);result.put("protocol",devices.findById(id).orElseThrow().getProtocol());
        var rows=jdbc.queryForList("SELECT enabled,activated_at,pending_native,last_gateway_at,last_success_at,last_error,position_cursor,audit_cursor FROM tracking_gateway_devices WHERE device_id=?",id);
        result.put("connection",rows.isEmpty()?null:rows.get(0));return result;
    }
    public record Connection(boolean enabled,String protocol){}
    @Transactional
    public Map<String,Object> connect(UUID id,Connection request){
        var device=directory.require(id,PlatformCapability.DEVICE_MANAGE);
        entities.refresh(device,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        directory.require(id,PlatformCapability.DEVICE_MANAGE);
        if(!request.enabled()){
            jdbc.update("UPDATE tracking_gateway_devices SET enabled=CASE WHEN activated_at IS NULL THEN false ELSE enabled END,pending_native=activated_at IS NOT NULL,updated_at=CURRENT_TIMESTAMP WHERE device_id=?",id);
            audit(id,"NATIVE_INTAKE_REQUESTED");return status(id);
        }
        if(!history.enabled())throw new BadRequestException("The tracking gateway is not enabled by the operator");
        if(device.getGatewayDevice()!=null||"fuel sensor".equalsIgnoreCase(device.getDeviceType()))throw new BadRequestException("Choose the vehicle's primary tracker");
        licences.require(id,"control");
        var protocol=protocols.stream().filter(p->p.id().equals(request.protocol())).findFirst().orElseThrow(()->new BadRequestException("Choose a configured gateway protocol"));
        // Enrolment is idempotent in the gateway. Only the scoped local tracker's IMEI may be provisioned.
        JsonNode found=json(client.get().uri(uri->uri.path("/api/devices").queryParam("uniqueId",device.getImei()).build()).retrieve().body(String.class));
        Long remote=null;
        if(found!=null&&found.isArray())for(var row:found)if(device.getImei().equals(row.path("uniqueId").asText()))remote=row.path("id").asLong();
        if(remote==null){
            JsonNode created=json(client.post().uri("/api/devices").body(Map.of("name",device.getName(),"uniqueId",device.getImei(),"model",Objects.toString(device.getModel(),""),"attributes",Map.of())).retrieve().body(String.class));
            if(created==null||created.path("id").asLong()<=0)throw new BadRequestException("The gateway could not register the tracker");
            remote=created.get("id").asLong();
        }else if(device.getModel()!=null&&found!=null){
            for(var row:found)if(row.path("id").asLong()==remote&&!device.getModel().equals(row.path("model").asText())){
                var updated=((com.fasterxml.jackson.databind.node.ObjectNode)row).deepCopy();updated.put("model",device.getModel());
                client.put().uri("/api/devices/{id}",remote).contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(updated.toString()).retrieve().toBodilessEntity();
            }
        }
        int connected=jdbc.update("""
            INSERT INTO tracking_gateway_devices(device_id,provider_device_id,enabled) VALUES(?,?,true)
            ON CONFLICT(device_id) DO UPDATE SET enabled=true,pending_native=false,updated_at=CURRENT_TIMESTAMP
            WHERE tracking_gateway_devices.provider_device_id=EXCLUDED.provider_device_id
            """,id,remote);
        if(connected!=1)throw new BadRequestException("Gateway identity changed; operator review is required");
        device.setProtocol(protocol.id());devices.save(device);audit(id,"GATEWAY_ENABLED");return status(id);
    }
    public Map<String,Object> fuelSetup(UUID id){
        var tracker=directory.require(id,PlatformCapability.DEVICE_READ);
        boolean allowed=licences.permits(id,"fuel");
        var result=new LinkedHashMap<String,Object>();result.put("deviceId",id);result.put("fuelEntitled",allowed);
        result.put("gateway",status(id));
        if(!allowed){result.put("sources",List.of());result.put("attributes",Map.of());result.put("nextAction","Assign an active Advanced + AI licence to this tracker");return result;}
        UUID account=tracker.getOrganisation()==null?null:tracker.getOrganisation().getId();
        var sources=jdbc.queryForList("SELECT f.*,d.name,d.tank_capacity_liters,d.fuel_calibration_json FROM fuel_sources f JOIN devices d ON d.id=f.sensor_id WHERE f.gateway_id=? AND f.organisation_id=? AND d.organisation_id=f.organisation_id AND d.gateway_device_id=f.gateway_id AND d.archived_at IS NULL",id,account);
        JsonNode attributes=mapper.createObjectNode();Instant at=null;
        var samples=jdbc.queryForList("SELECT attributes,event_time FROM gateway_sensor_samples WHERE device_id=? AND organisation_id=?",id,account);
        if(!samples.isEmpty()){
            try{attributes=mapper.readTree((String)samples.get(0).get("attributes"));}catch(java.io.IOException invalid){throw new IllegalStateException("Invalid saved gateway attributes");}
            at=com.trackpro.service.SqlInstant.read(samples.get(0).get("event_time"));
            if(tracker.getDataVisibleFrom()!=null&&at.isBefore(tracker.getDataVisibleFrom())){attributes=mapper.createObjectNode();at=null;}
        }
        var diagnostics=new ArrayList<Map<String,Object>>();
        for(var source:sources){
            JsonNode curve=null;try{if(source.get("fuel_calibration_json")!=null)curve=mapper.readTree((String)source.get("fuel_calibration_json"));}catch(java.io.IOException ignored){}
            var value=FuelConversion.convert(attributes,(String)source.get("attribute_key"),(String)source.get("unit"),((Number)source.get("scale")).doubleValue(),((Number)source.get("value_offset")).doubleValue(),source.get("tank_capacity_liters")==null?null:((Number)source.get("tank_capacity_liters")).doubleValue(),curve);
            var item=new LinkedHashMap<String,Object>(source);item.remove("fuel_calibration_json");item.put("calibration",plain(curve));item.put("state",value.state());item.put("liters",value.liters());item.put("percent",value.percent());item.put("raw",value.raw());diagnostics.add(item);
        }
        result.put("sources",diagnostics);result.put("attributes",plain(attributes));result.put("sampleTime",at);
        result.put("stale",at==null||at.isBefore(Instant.now().minusSeconds(300)));
        result.put("nextAction",sources.isEmpty()?"Add a fuel input from an observed tracker attribute":at==null?"Wait for tracker telemetry":"Check each input's signal and calibration status");
        return result;
    }
    public record Source(UUID sensorId,String name,String sourceType,String attributeKey,String unit,double scale,double offset,
                         Double capacity,Object calibration){}
    /** The web layer and RestClient use a different JSON library generation; exchange text and plain values with them. */
    private JsonNode json(String body){try{return body==null||body.isBlank()?null:mapper.readTree(body);}catch(java.io.IOException invalid){throw new IllegalStateException("The gateway returned invalid JSON");}}
    private Object plain(JsonNode node){return node==null||node.isNull()?null:mapper.convertValue(node,Object.class);}
    @Transactional
    public Map<String,Object> saveSource(UUID id,Source request){
        var tracker=directory.require(id,PlatformCapability.DEVICE_MANAGE);licences.require(id,"fuel");
        entities.refresh(tracker,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        directory.require(id,PlatformCapability.DEVICE_MANAGE);licences.require(id,"fuel");
        if(tracker.getOrganisation()==null||tracker.getGatewayDevice()!=null||"fuel sensor".equalsIgnoreCase(tracker.getDeviceType()))throw new BadRequestException("Choose an account-owned primary tracker");
        if(!Set.of("ANALOG","RS485","BLE","CAN","OBD","DIRECT").contains(request.sourceType()==null?"":request.sourceType())||!Set.of("raw","percent","liters").contains(request.unit()==null?"":request.unit()))throw new BadRequestException("Choose the input type and unit");
        if(request.attributeKey()==null||!request.attributeKey().matches("[A-Za-z][A-Za-z0-9_]{0,79}"))throw new BadRequestException("Enter a valid telemetry attribute");
        if(!Double.isFinite(request.scale())||request.scale()<=0||!Double.isFinite(request.offset()))throw new BadRequestException("Scale must be positive and scale/offset must be finite");
        if(request.capacity()==null||!Double.isFinite(request.capacity())||request.capacity()<=0||request.capacity()>30000)throw new BadRequestException("Enter a tank capacity between 0 and 30000 litres");
        if(Set.of("fuelUsed","fuelConsumption","hours","rpm","totalDistance","odometer","obdOdometer").contains(request.attributeKey()))throw new BadRequestException("This attribute measures consumption or engine activity, not tank level");
        if(request.name()==null||request.name().isBlank()||request.name().length()>120)throw new BadRequestException("Enter an input name (maximum 120 characters)");
        DeviceEntity sensor;
        if(request.sensorId()==null){
            capacity.check(null,tracker.getOrganisation().getId(),"Fuel Sensor",id,1);
            sensor=new DeviceEntity();sensor.setImei("FUEL"+UUID.randomUUID().toString().replace("-","").substring(0,24));sensor.setDeviceType("Fuel Sensor");
            sensor.setOrganisation(tracker.getOrganisation());sensor.setOwner(tracker.getOwner());sensor.setGatewayDevice(tracker);
        }else{
            sensor=directory.require(request.sensorId(),PlatformCapability.DEVICE_MANAGE);
            if(!"fuel sensor".equalsIgnoreCase(sensor.getDeviceType())||sensor.getGatewayDevice()==null||!id.equals(sensor.getGatewayDevice().getId())||sensor.getOrganisation()==null||!tracker.getOrganisation().getId().equals(sensor.getOrganisation().getId()))throw new BadRequestException("Fuel input is not linked to this tracker and account");
        }
        JsonNode curve=request.calibration()==null?null:mapper.valueToTree(request.calibration());
        if("raw".equals(request.unit())&&curve!=null&&!curve.isNull()){
            if(!curve.isArray()||curve.size()<2||curve.size()>256)throw new BadRequestException("Use 2–256 calibration points");
            double previous=-1,liters=-1;
            for(var point:curve){Double raw=GatewayPositionMapper.number(point,"level"),volume=GatewayPositionMapper.number(point,"liters");
                if(raw==null||volume==null||raw<=previous||volume<liters||raw<0||volume<0||volume>request.capacity())throw new BadRequestException("Calibration requires increasing raw values and non-decreasing litres within tank capacity");previous=raw;liters=volume;}
        }
        Double oldCapacity=sensor.getTankCapacityLiters();String oldCurve=sensor.getFuelCalibrationJson();
        sensor.setName(request.name().trim());sensor.setTankCapacityLiters(request.capacity());
        // Mapping and calibration are saved atomically. Changing a map cannot silently reuse another signal's curve.
        sensor.setFuelCalibrationJson("raw".equals(request.unit())&&curve!=null&&!curve.isNull()?curve.toString():null);
        sensor=devices.saveAndFlush(sensor);
        var old=jdbc.queryForList("SELECT * FROM fuel_sources WHERE sensor_id=? FOR UPDATE",sensor.getId());
        boolean changed=!java.util.Objects.equals(oldCapacity,sensor.getTankCapacityLiters())||!java.util.Objects.equals(oldCurve,sensor.getFuelCalibrationJson())||old.isEmpty()||!request.attributeKey().equals(old.get(0).get("attribute_key"))||!request.unit().equals(old.get(0).get("unit"))||Double.compare(request.scale(),((Number)old.get(0).get("scale")).doubleValue())!=0||Double.compare(request.offset(),((Number)old.get(0).get("value_offset")).doubleValue())!=0;
        if(changed){measurementBoundary.reset(sensor);devices.save(sensor);}
        jdbc.update("""
            INSERT INTO fuel_sources(sensor_id,gateway_id,organisation_id,source_type,attribute_key,unit,scale,value_offset) VALUES(?,?,?,?,?,?,?,?)
            ON CONFLICT(sensor_id) DO UPDATE SET gateway_id=EXCLUDED.gateway_id,organisation_id=EXCLUDED.organisation_id,source_type=EXCLUDED.source_type,attribute_key=EXCLUDED.attribute_key,
                unit=EXCLUDED.unit,scale=EXCLUDED.scale,value_offset=EXCLUDED.value_offset,updated_at=CURRENT_TIMESTAMP,
                effective_from=CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE fuel_sources.effective_from END
            """,sensor.getId(),id,tracker.getOrganisation().getId(),request.sourceType(),request.attributeKey(),request.unit(),request.scale(),request.offset(),changed);
        audit(sensor.getId(),"FUEL_SOURCE_SAVED");return fuelSetup(id);
    }
    private void audit(UUID subject,String operation){
        jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,'DEVICE_CHANGE',?,?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),CurrentUser.userId(),subject,"{\"operation\":\""+operation+"\"}");
    }
}
