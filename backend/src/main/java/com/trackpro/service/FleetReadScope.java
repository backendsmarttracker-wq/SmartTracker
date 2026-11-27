package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.security.DeviceScope;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Bounded synchronous analytics inputs. Overflow fails explicitly; totals never describe a truncated fleet. */
@Service @Transactional(readOnly=true)
public class FleetReadScope {
    private final DeviceScope scope;private final DeviceRepository devices;private final DeviceLicenceGate licences;private final NamedParameterJdbcTemplate jdbc;
    public FleetReadScope(DeviceScope scope,DeviceRepository devices,DeviceLicenceGate licences,NamedParameterJdbcTemplate jdbc){this.scope=scope;this.devices=devices;this.licences=licences;this.jdbc=jdbc;}
    public List<DeviceEntity> devices(List<UUID> selected,String module,String kind){
        if(!Set.of("control","history","fuel","video","reports","maintenance","ai").contains(module))throw new BadRequestException("Unknown fleet module");
        var selection=scope.resolve(selected);
        String filter=switch(kind){case "all"->"";case "sensors"->" AND lower(coalesce(d.device_type,''))='fuel sensor'";case "cameras"->" AND lower(coalesce(d.device_type,''))='dashcam'";case "vehicles"->" AND lower(coalesce(d.device_type,''))<>'fuel sensor' AND (lower(coalesce(d.device_type,''))<>'dashcam' OR d.gateway_device_id IS NULL)";default->throw new BadRequestException("Unknown device kind");};
        var ids=jdbc.queryForList("SELECT d.id FROM devices d WHERE "+DeviceScope.predicate()+("fuel".equals(module)&&"sensors".equals(kind)?FuelInputPredicate.SQL:filter)+" ORDER BY d.id LIMIT 1001",selection.parameters(),UUID.class);
        if(ids.size()>1000)throw new BadRequestException("Synchronous analytics supports at most 1000 registry devices. Select a narrower account scope.");
        var rows=new HashMap<UUID,DeviceEntity>();
        for(int offset=0;offset<ids.size();offset+=200){
            var batch=ids.subList(offset,Math.min(offset+200,ids.size()));var allowed=licences.permitted(batch,module);
            if(allowed.isEmpty())continue;
            var scoped=devices.findScopedDirectoryRows(batch,selection.global(),selection.personal(),selection.actor(),selection.accounts().isEmpty()?Set.of(new UUID(0,0)):selection.accounts());
            for(var device:scoped){
                if(!allowed.contains(device.getId()))continue;
                var gateway=device.getGatewayDevice();
                if(gateway!=null&&(device.getOrganisation()==null||gateway.getOrganisation()==null||!device.getOrganisation().getId().equals(gateway.getOrganisation().getId())))continue;
                rows.put(device.getId(),device);
            }
        }
        return ids.stream().filter(rows::containsKey).map(rows::get).toList();
    }
    public static <T> List<T> bounded(List<T> rows,int maximum){if(rows.size()>maximum)throw new BadRequestException("This synchronous report is too large. Choose a shorter period or narrower account scope.");return rows;}
    public String entitlementKey(List<DeviceEntity> fleet){
        if(fleet.size()>1000)throw new BadRequestException("Select at most 1000 devices");
        var ids=fleet.stream().map(DeviceEntity::getId).toList();var state=new TreeMap<String,Set<UUID>>();
        for(String module:List.of("control","history","fuel","video")){
            var allowed=new TreeSet<UUID>();for(int offset=0;offset<ids.size();offset+=200)allowed.addAll(licences.permitted(ids.subList(offset,Math.min(offset+200,ids.size())),module));state.put(module,allowed);
        }
        return com.trackpro.security.TokenHasher.sha256Hex(state.toString());
    }
}
