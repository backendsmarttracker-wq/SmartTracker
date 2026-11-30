package com.trackpro.controller;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.dto.device.DeviceDto;
import com.trackpro.exception.*;
import com.trackpro.security.*;
import com.trackpro.service.*;
import com.trackpro.licensing.ScopedLicenceSql;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.web.PageableDefault;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/devices")
public class FleetDirectoryController {
    @org.springframework.beans.factory.annotation.Autowired private DeviceAccountLinkService accountLinks;
    private final DeviceScope scopes;private final DeviceDirectoryService directory;private final NamedParameterJdbcTemplate jdbc;
    private final DeviceService devices;private final AdminDeviceService admin;private final ObjectMapper mapper;
    public FleetDirectoryController(DeviceScope scopes,DeviceDirectoryService directory,NamedParameterJdbcTemplate jdbc,DeviceService devices,AdminDeviceService admin,ObjectMapper mapper){this.scopes=scopes;this.directory=directory;this.jdbc=jdbc;this.devices=devices;this.admin=admin;this.mapper=mapper;}
    public record Filters(String kind,String status,String deviceType,String carrier,Boolean hasSim,UUID accountId,String search,List<UUID> organisationId) {}
    record Query(String prefix,String where,MapSqlParameterSource params,List<UUID> selected) {}
    private static final String FRESH="(coalesce(d.last_communication_at,t.received_at)>=:freshAfter AND coalesce(d.last_communication_at,t.received_at)<=:now)";
    private static final String MOTION="CASE WHEN t.device_id IS NULL OR NOT "+FRESH+" THEN 'inactive' WHEN t.speed_kph>5 THEN 'moving' WHEN t.ignition=true THEN 'idle' ELSE 'stopped' END";
    private static final String CONNECTION="CASE WHEN t.device_id IS NULL THEN 'never' WHEN "+FRESH+" THEN 'online' ELSE 'offline' END";
    private Query query(Filters filters,boolean status) {
        var scope=scopes.resolve(filters.organisationId());var params=scope.parameters();var now=Instant.now();
        params.addValue("now",Timestamp.from(now)).addValue("licenceNow",Timestamp.from(now)).addValue("freshAfter",Timestamp.from(now.minusSeconds(900)));
        String fields="id,organisation_id,owner_user_id,device_type,gateway_device_id,data_visible_from,sim_number,sim_card,mobile_carrier,name,imei,vehicle_plate,created_at,last_communication_at";
        String prefix="WITH RECURSIVE scoped("+fields+") AS (SELECT "+Arrays.stream(fields.split(",")).map(field->"d."+field).collect(java.util.stream.Collectors.joining(","))+" FROM devices d WHERE "+DeviceScope.fleetPredicate()+") "+ScopedLicenceSql.CTES;
        String where=" FROM scoped d LEFT JOIN organisations o ON o.id=d.organisation_id LEFT JOIN device_latest_state t ON t.device_id=d.id AND (d.data_visible_from IS NULL OR t.event_time>=d.data_visible_from) AND "+ScopedLicenceSql.permits("d","control")+" WHERE 1=1";
        if("vehicles".equals(filters.kind()))where+=" AND lower(coalesce(d.device_type,''))<>'fuel sensor' AND (lower(coalesce(d.device_type,''))<>'dashcam' OR d.gateway_device_id IS NULL)";
        else if(filters.kind()!=null&&!filters.kind().equals("all"))throw new BadRequestException("Unknown fleet kind");
        if(filters.accountId()!=null){scopes.resolve(List.of(filters.accountId()));where+=" AND d.organisation_id=:account";params.addValue("account",filters.accountId());}
        for(var entry:new String[][]{{"deviceType",filters.deviceType(),"d.device_type"},{"carrier",filters.carrier(),"d.mobile_carrier"}})if(entry[1]!=null&&!entry[1].isBlank()){if(entry[1].length()>120)throw new BadRequestException("Filter is too long");where+=" AND lower("+entry[2]+")=:"+entry[0];params.addValue(entry[0],entry[1].trim().toLowerCase(Locale.ROOT));}
        if(filters.hasSim()!=null)where+=" AND "+(filters.hasSim()?"":"NOT ")+"(coalesce(nullif(trim(d.sim_number),''),nullif(trim(d.sim_card),'')) IS NOT NULL)";
        if(filters.search()!=null&&!filters.search().isBlank()){if(filters.search().length()>200)throw new BadRequestException("Search at most 200 characters");where+=" AND (lower(d.name) LIKE :search ESCAPE '!' OR lower(d.imei) LIKE :search ESCAPE '!' OR lower(coalesce(d.vehicle_plate,'')) LIKE :search ESCAPE '!')";params.addValue("search","%"+filters.search().trim().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%");}
        if(status&&filters.status()!=null&&!filters.status().isBlank()){
            if(!Set.of("moving","idle","stopped","inactive","online","offline","never").contains(filters.status()))throw new BadRequestException("Unknown fleet status");
            where+=" AND ("+(Set.of("online","offline","never").contains(filters.status())?CONNECTION:MOTION)+")=:status";params.addValue("status",filters.status());
        }
        return new Query(prefix,where,params,filters.organisationId());
    }
    @GetMapping("/filter") @Transactional(readOnly=true)
    public Page<Map<String,Object>> page(@ModelAttribute Filters filters,@PageableDefault(size=25)Pageable page) {
        if(page.isUnpaged()||page.getPageSize()>200||page.getOffset()>1000000)throw new BadRequestException("Choose 1–200 rows per page");
        var q=query(filters,true);String order="d.created_at DESC";
        if(page.getSort().isSorted()){var sort=page.getSort().iterator().next();String column=switch(sort.getProperty()){case "vehiclePlate"->"d.vehicle_plate";case "name"->"d.name";case "imei"->"d.imei";case "deviceType"->"d.device_type";case "organisationName"->"o.name";case "status"->"("+("vehicles".equals(filters.kind())?MOTION:CONNECTION)+")";case "createdAt"->"d.created_at";default->throw new BadRequestException("Unknown sort column");};order=column+" "+sort.getDirection().name()+" NULLS LAST";}
        long total=jdbc.queryForObject(q.prefix()+" SELECT count(*)"+q.where(),q.params(),Long.class);
        var statuses=new HashMap<UUID,String>();var ids=jdbc.query(q.prefix()+" SELECT d.id,"+("vehicles".equals(filters.kind())?MOTION:CONNECTION)+" AS live_status"+q.where()+" ORDER BY "+order+",d.id LIMIT :size OFFSET :offset",q.params().addValue("size",page.getPageSize()).addValue("offset",page.getOffset()),(r,i)->{UUID id=r.getObject("id",UUID.class);statuses.put(id,r.getString("live_status"));return id;});
        var rows=directory.selectedRows(ids,q.selected()).stream().map(DeviceService::toDto).map(dto->{Map<String,Object> row=mapper.convertValue(dto,new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>(){});row.put("registrationStatus",row.get("status"));row.put("status",statuses.get(dto.id()));return row;}).toList();
        return new PageImpl<>(rows,page,total);
    }
    @GetMapping("/summary")
    public Map<String,Long> summary(@ModelAttribute Filters filters){
        var q=query(filters,false);var result=new LinkedHashMap<String,Long>();
        for(String key:List.of("total","moving","idle","stopped","inactive","online","offline","never"))result.put(key,0L);
        // Group the projected statuses: repeated timestamp parameters in CASE expressions have distinct PostgreSQL bind positions.
        jdbc.query(q.prefix()+" SELECT motion,connection,count(*) AS count FROM (SELECT "+MOTION+" AS motion,"+CONNECTION+" AS connection"+q.where()+") fleet_status GROUP BY motion,connection",q.params(),(org.springframework.jdbc.core.RowCallbackHandler)r->{long count=r.getLong("count");result.merge("total",count,Long::sum);result.merge(r.getString("motion"),count,Long::sum);result.merge(r.getString("connection"),count,Long::sum);});return result;
    }
    public record Bulk(@NotEmpty @Size(max=200)List<@NotNull UUID> ids,@NotBlank @Pattern(regexp="archive|assign")String action,UUID organisationId) {}
    @PostMapping("/bulk") @Transactional
    public Map<String,Integer> bulk(@Valid @RequestBody Bulk request){
        var ids=request.ids().stream().distinct().sorted().toList();for(var id:ids)directory.require(id,PlatformCapability.DEVICE_MANAGE);
        if(request.action().equals("assign")){
            if(CurrentUser.principal().roles().stream().noneMatch(Set.of("SUPER_ADMIN","ADMIN","TENANT_ADMIN")::contains))throw new org.springframework.security.access.AccessDeniedException("Account administrator access required");
            if(request.organisationId()==null)throw new BadRequestException("Choose a destination account");directory.requireAccount(request.organisationId(),PlatformCapability.DEVICE_MANAGE);
            // Primary move: ownership and a free same-plan seat in the destination account change together.
            for(var id:ids)accountLinks.link(id,request.organisationId(),DeviceAccountLinkService.Mode.PRIMARY);
        }else for(var id:ids)devices.deleteMine(id);
        return Map.of("updated",ids.size());
    }
}
