package com.trackpro.ai;
import com.trackpro.ai.insight.FleetInsight;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.security.DeviceScope;
import com.trackpro.service.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @Transactional(readOnly=true)
public class InsightVisibility {
    private final DeviceDirectoryService devices;private final DeviceLicenceGate licences;private final MaintenanceWorkspaceService maintenance;private final DeviceScope scope;
    public InsightVisibility(DeviceDirectoryService devices,DeviceLicenceGate licences,MaintenanceWorkspaceService maintenance,DeviceScope scope){this.devices=devices;this.licences=licences;this.maintenance=maintenance;this.scope=scope;}
    public DeviceScope.Selection scope(List<UUID> selected){return scope.resolve(selected);}
    public List<FleetInsight> visible(List<FleetInsight> source,List<UUID> selected){
        FleetReadScope.bounded(source,1000);
        var ids=source.stream().map(FleetInsight::getEntityId).filter(Objects::nonNull).distinct().toList();
        var allowed=new HashMap<String,Set<UUID>>();for(String module:List.of("ai","control","fuel","video","maintenance"))allowed.put(module,new HashSet<>());
        for(int offset=0;offset<ids.size();offset+=200){
            var visible=devices.selectedRows(ids.subList(offset,Math.min(offset+200,ids.size())),selected).stream().map(com.trackpro.model.DeviceEntity::getId).toList();
            for(String module:allowed.keySet())allowed.get(module).addAll(licences.permitted(visible,module));
        }
        var workIds=source.stream().filter(item->"MAINTENANCE".equalsIgnoreCase(item.getCategory())).map(FleetInsight::getEntityId).filter(Objects::nonNull).distinct().toList();
        var unlinked=maintenance.unlinkedIds(workIds,selected);
        return source.stream().filter(item->{String category=String.valueOf(item.getCategory()).toUpperCase(Locale.ROOT);String module=switch(category){case "FUEL"->"fuel";case "DRIVERS","VIDEO"->"video";case "MAINTENANCE","COMPLIANCE"->"maintenance";default->"control";};if(item.getEntityId()==null)return false;/* every visible insight is about a vehicle, device or work item the viewer can read */return category.equals("MAINTENANCE")&&unlinked.contains(item.getEntityId())||allowed.get("ai").contains(item.getEntityId())&&allowed.get(module).contains(item.getEntityId());}).toList();
    }
}
