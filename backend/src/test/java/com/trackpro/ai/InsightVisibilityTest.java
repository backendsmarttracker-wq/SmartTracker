package com.trackpro.ai;
import com.trackpro.ai.insight.FleetInsight;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.DeviceEntity;
import com.trackpro.security.DeviceScope;
import com.trackpro.service.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class InsightVisibilityTest {
    final DeviceDirectoryService devices=mock(DeviceDirectoryService.class);final DeviceLicenceGate gate=mock(DeviceLicenceGate.class);final MaintenanceWorkspaceService maintenance=mock(MaintenanceWorkspaceService.class);
    final InsightVisibility visibility=new InsightVisibility(devices,gate,maintenance,mock(DeviceScope.class));
    FleetInsight insight(UUID device,String category){var item=new FleetInsight();item.setEntityId(device);item.setCategory(category);return item;}
    @Test void downgradeHidesFuelInsightsWhileTrackingStaysAvailable(){
        UUID id=UUID.randomUUID();var device=new DeviceEntity();device.setId(id);when(devices.selectedRows(List.of(id),null)).thenReturn(List.of(device));when(gate.permitted(List.of(id),"ai")).thenReturn(Set.of(id));when(gate.permitted(List.of(id),"control")).thenReturn(Set.of(id));when(gate.permitted(List.of(id),"fuel")).thenReturn(Set.of(id),Set.of());
        var fuel=insight(id,"FUEL");var tracking=insight(id,"DEVICES");var source=List.of(fuel,tracking);
        assertEquals(2,visibility.visible(source,null).size());assertEquals(List.of(tracking),visibility.visible(source,null));
    }
    @Test void foreignDevicesCannotUseAnOtherwiseValidLicence(){var id=UUID.randomUUID();assertTrue(visibility.visible(List.of(insight(id,"FUEL")),List.of(UUID.randomUUID())).isEmpty());verify(gate).permitted(List.of(),"fuel");}
    @Test void unlinkedMaintenanceUsesActualRecordScopeRatherThanVehicleIdentity(){
        UUID record=UUID.randomUUID();when(maintenance.unlinkedIds(List.of(record),null)).thenReturn(Set.of(record));var item=insight(record,"MAINTENANCE");assertEquals(List.of(item),visibility.visible(List.of(item),null));assertTrue(visibility.visible(List.of(insight(record,"FUEL")),null).isEmpty());
    }
    @Test void anInsightWithoutAnEntityIsHiddenInsteadOfFailingTheDashboard(){
        when(maintenance.unlinkedIds(any(),any())).thenReturn(Set.of());
        assertTrue(visibility.visible(List.of(insight(null,"MAINTENANCE"),insight(null,"DEVICES")),null).isEmpty());
    }
}
