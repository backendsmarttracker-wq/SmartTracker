package com.trackpro.service;

import com.trackpro.dto.device.DeviceDto;
import com.trackpro.exception.*;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.security.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @Transactional(readOnly=true)
public class DeviceDirectoryService {
    private final NamedParameterJdbcTemplate jdbc;private final DeviceRepository devices;private final DeviceScope scopes;private final PageCursor cursors;
    public DeviceDirectoryService(NamedParameterJdbcTemplate jdbc,DeviceRepository devices,DeviceScope scopes,PageCursor cursors){this.jdbc=jdbc;this.devices=devices;this.scopes=scopes;this.cursors=cursors;}
    public record CursorPage(List<DeviceDto> content,String nextCursor,boolean hasMore,Instant asOf){}
    public void validateSelection(List<UUID> selected){scopes.resolve(selected);}
    public List<DeviceEntity> selectedRows(List<UUID> ids,List<UUID> selected){
        if(ids.size()>200)throw new BadRequestException("Select at most 200 devices");
        var scope=scopes.resolve(selected);
        if(ids.isEmpty())return List.of();
        var found=new HashMap<UUID,DeviceEntity>();scopedRows(ids,scope).forEach(device->found.put(device.getId(),device));
        return ids.stream().filter(found::containsKey).map(found::get).toList();
    }
    private static String predicate(){return DeviceScope.predicate()+" AND (lower(d.name) LIKE :search ESCAPE '!' OR lower(d.imei) LIKE :search ESCAPE '!' OR lower(coalesce(d.vehicle_plate,'')) LIKE :search ESCAPE '!')";}
    private static String search(String value){if(value==null||value.length()>200)throw new BadRequestException("Search must be at most 200 characters");return "%"+value.trim().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";}
    public Page<DeviceDto> page(Pageable pageable,String search,List<UUID> selected){
        return page(pageable,search,selected,"all");
    }
    public Page<DeviceDto> page(Pageable pageable,String search,List<UUID> selected,String kind){
        if(pageable.isUnpaged()||pageable.getPageSize()>200||pageable.getOffset()>1000000)throw new BadRequestException("Choose a page size of at most 200");
        var scope=scopes.resolve(selected);var params=scope.parameters().addValue("search",search(search)).addValue("size",pageable.getPageSize()).addValue("offset",pageable.getOffset());
        String base=" FROM devices d LEFT JOIN organisations o ON o.id=d.organisation_id WHERE "+predicate()+kind(kind);
        long total=jdbc.queryForObject("SELECT count(*)"+base,params,Long.class);
        String order=sort(pageable.getSort());
        var ids=jdbc.queryForList("SELECT d.id"+base+" ORDER BY "+order+",d.id LIMIT :size OFFSET :offset",params,UUID.class);
        return new PageImpl<>(rows(ids,scope),pageable,total);
    }
    public CursorPage cursor(String after,int limit,String query,List<UUID> selected){
        return cursor(after,limit,query,selected,"all");
    }
    public CursorPage cursor(String after,int limit,String query,List<UUID> selected,String kind){
        if(limit<1||limit>200)throw new BadRequestException("Choose 1–200 records per cursor page");
        var scope=scopes.resolve(selected);String normalized=search(query);
        String kindFilter=kind(kind);
        String context=cursors.context(scope.actor()+"|"+scope.global()+"|"+scope.personal()+"|"+new TreeSet<>(scope.accounts())+"|"+normalized+"|"+kindFilter);
        PageCursor.Anchor anchor=after==null?null:cursors.decode(after,context);Instant asOf=anchor==null?Instant.now():anchor.asOf();
        var params=scope.parameters().addValue("search",normalized).addValue("size",limit+1).addValue("asOf",Timestamp.from(asOf));
        String anchorSql="";
        if(anchor!=null){params.addValue("created",Timestamp.from(anchor.createdAt())).addValue("lastId",anchor.id());anchorSql=" AND (d.created_at<:created OR (d.created_at=:created AND d.id<:lastId))";}
        var anchors=jdbc.query("SELECT d.id,d.created_at FROM devices d WHERE "+predicate()+kindFilter+" AND d.created_at<=:asOf"+anchorSql+" ORDER BY d.created_at DESC,d.id DESC LIMIT :size",params,
                (row,index)->new PageCursor.Anchor(1,row.getObject("id",UUID.class),row.getTimestamp("created_at").toInstant(),asOf,context));
        boolean more=anchors.size()>limit;var visible=anchors.subList(0,Math.min(limit,anchors.size()));
        String next=more?cursors.encode(visible.get(visible.size()-1)):null;
        return new CursorPage(rows(visible.stream().map(PageCursor.Anchor::id).toList(),scope),next,more,asOf);
    }
    @Transactional
    public DeviceEntity require(UUID id,PlatformCapability capability){
        var scope=scopes.resolve(null,capability);
        if(capability.write()){
            var allowed=jdbc.queryForList("SELECT d.id FROM devices d WHERE d.id=:id AND "+DeviceScope.predicate()+" FOR UPDATE",scope.parameters().addValue("id",id),UUID.class);
            if(allowed.isEmpty())throw new NotFoundException("Device not found");
        }
        var device=scopedRows(List.of(id),scope).stream().findFirst().orElseThrow(()->new NotFoundException("Device not found"));
        if(capability.write()){
            if(device.getOrganisation()==null)throw new org.springframework.security.access.AccessDeniedException("Assign the device to an active account before changing it");
            scopes.resolve(List.of(device.getOrganisation().getId()),capability);
        }
        return device;
    }
    public void requireAccount(UUID id,PlatformCapability capability){scopes.resolve(List.of(id),capability);}
    private List<DeviceDto> rows(List<UUID> ids,DeviceScope.Selection scope){
        if(ids.isEmpty())return List.of();var found=new HashMap<UUID,DeviceEntity>();scopedRows(ids,scope).forEach(device->found.put(device.getId(),device));
        return ids.stream().filter(found::containsKey).map(id->DeviceService.toDto(found.get(id))).toList();
    }
    private List<DeviceEntity> scopedRows(List<UUID> ids,DeviceScope.Selection scope){return devices.findScopedDirectoryRows(ids,scope.global(),scope.personal(),scope.actor(),scope.accounts().isEmpty()?Set.of(new UUID(0,0)):scope.accounts());}
    private static String kind(String value){return switch(value==null?"all":value){
        case "all"->"";
        case "sensors"->" AND lower(coalesce(d.device_type,''))='fuel sensor'";
        case "fuel-inputs"->FuelInputPredicate.SQL;
        case "cameras"->" AND lower(coalesce(d.device_type,''))='dashcam'";
        case "vehicles"->" AND lower(coalesce(d.device_type,''))<>'fuel sensor' AND (lower(coalesce(d.device_type,''))<>'dashcam' OR d.gateway_device_id IS NULL)";
        default->throw new BadRequestException("Unknown device kind");
    };}
    private static String sort(Sort sort){
        if(sort.isUnsorted())return "d.created_at DESC";
        if(sort.stream().count()>2)throw new BadRequestException("Choose at most two sort columns");
        var parts=new ArrayList<String>();
        for(var item:sort){String column=switch(item.getProperty()){case "id"->"d.id";case "name"->"d.name";case "imei"->"d.imei";case "vehiclePlate"->"d.vehicle_plate";case "deviceType"->"d.device_type";case "organisationName"->"o.name";case "status"->"d.status";case "createdAt"->"d.created_at";default->throw new BadRequestException("Unknown sort column");};parts.add(column+" "+item.getDirection().name()+" NULLS LAST");}
        return String.join(",",parts);
    }
}
