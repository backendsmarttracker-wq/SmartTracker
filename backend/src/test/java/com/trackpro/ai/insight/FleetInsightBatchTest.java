package com.trackpro.ai.insight;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.ai.FleetToolRegistry;
import com.trackpro.alert.AlertType;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.AccountTree;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FleetInsightBatchTest {
    final FleetInsightRepository insights=mock(FleetInsightRepository.class);
    final DeviceRepository devices=mock(DeviceRepository.class);
    final TelemetryEventRepository telemetry=mock(TelemetryEventRepository.class);
    final MaintenanceRepository maintenance=mock(MaintenanceRepository.class);
    final InsightScanSource source=mock(InsightScanSource.class);
    final DeviceLicenceGate licences=mock(DeviceLicenceGate.class);
    final AccountTree accounts=mock(AccountTree.class);
    final PlatformTransactionManager manager=mock(PlatformTransactionManager.class);
    final FleetInsightEngine engine=new FleetInsightEngine(insights,devices,telemetry,mock(DeviceAlertRepository.class),maintenance,new ObjectMapper(),30,6,24,120,source,licences,accounts,manager);
    FleetInsightBatchTest(){
        when(licences.permitted(anyCollection(),anyString())).thenAnswer(call->Set.copyOf(call.getArgument(0)));
        when(manager.getTransaction(any())).thenAnswer(call->new SimpleTransactionStatus());
        when(insights.save(any())).thenAnswer(call->call.getArgument(0));
    }
    DeviceEntity vehicle(UUID account){
        var d=new DeviceEntity();d.setId(UUID.randomUUID());d.setName("Test vehicle");d.setDeviceType("Tracker");
        var org=new OrganisationEntity();org.setId(account);d.setOrganisation(org);return d;
    }
    void directory(DeviceEntity... rows){when(devices.findDirectoryRows(anyCollection())).thenReturn(List.of(rows));}
    FleetToolRegistry.FleetScope scope(DeviceEntity d){return new FleetToolRegistry.FleetScope(UUID.randomUUID(),UUID.randomUUID(),"Parent administrator",List.of(d));}
    @Test void updatesOneOpenOfflineInsightAndUsesActualChildAccountWithoutAnOwner(){
        var d=vehicle(UUID.randomUUID());directory(d);var saved=new AtomicReference<FleetInsight>();
        when(insights.findOpen(anyString(),isNull(),eq(d.getOrganisation().getId()))).thenAnswer(call->Optional.ofNullable(saved.get()));
        when(insights.save(any())).thenAnswer(call->{FleetInsight row=call.getArgument(0);saved.set(row);return row;});
        var first=engine.scan(scope(d));var second=engine.scan(scope(d));
        assertThat(first.generated()).isEqualTo(1);assertThat(second.generated()).isZero();assertThat(second.duplicatesSuppressed()).isEqualTo(1);
        assertThat(saved.get().getSeverity()).isEqualTo("CRITICAL");assertThat(saved.get().getOrganisationId()).isEqualTo(d.getOrganisation().getId());
        assertThat(saved.get().getUserId()).isNull();verify(devices,never()).findAll();verify(telemetry,times(2)).findInsightLatestReports(List.of(d.getId()));
    }
    @Test void doesNotResolveUnexaminedOrForeignAccountInsights(){
        var d=vehicle(UUID.randomUUID());directory(d);var report=new TelemetryEvent();report.setDevice(d);report.setReceivedAt(Instant.now());
        when(telemetry.findInsightLatestReports(anyList())).thenReturn(List.of(report));
        var foreign=new FleetInsight();foreign.setEntityId(d.getId());foreign.setOrganisationId(UUID.randomUUID());foreign.setType("STALE_GPS");foreign.setCategory("DEVICES");foreign.setDedupeKey("STALE_GPS:"+d.getId());
        var sibling=new FleetInsight();sibling.setEntityId(UUID.randomUUID());sibling.setOrganisationId(d.getOrganisation().getId());sibling.setType("STALE_GPS");sibling.setCategory("DEVICES");sibling.setDedupeKey("STALE_GPS:"+sibling.getEntityId());
        when(insights.findEngineOpen(anyCollection(),any())).thenReturn(List.of(foreign,sibling));
        assertThat(engine.scan(scope(d)).resolved()).isZero();assertThat(foreign.getStatus()).isEqualTo("ACTIVE");assertThat(sibling.getStatus()).isEqualTo("ACTIVE");
    }
    @Test void fuelEventsCannotGenerateWithoutFuelEntitlement(){
        var d=vehicle(UUID.randomUUID());directory(d);when(licences.permitted(anyCollection(),eq("fuel"))).thenReturn(Set.of());
        when(source.alerts(anyList(),any(),any())).thenReturn(List.of(new InsightScanSource.AlertTotal(d.getId(),AlertType.FUEL_DRAINAGE,2000,"HIGH",Instant.now())));
        engine.scan(scope(d));verify(insights,never()).save(argThat(row->"FUEL".equals(row.getCategory())));
    }
    @Test void backgroundScanCommitsBoundedPagesAndIncludesThe101stVehicle(){
        var rows=new LinkedHashMap<UUID,DeviceEntity>();for(int i=0;i<101;i++){var d=vehicle(UUID.randomUUID());rows.put(d.getId(),d);}
        var ids=new ArrayList<>(rows.keySet());var first=ids.subList(0,100);var last=ids.subList(100,101);
        when(source.next(null,false)).thenReturn(first);when(source.next(first.get(99),false)).thenReturn(last);when(source.next(null,true)).thenReturn(List.of());
        when(devices.findDirectoryRows(anyCollection())).thenAnswer(call->((Collection<UUID>)call.getArgument(0)).stream().map(rows::get).toList());
        engine.scheduledScan();assertThat(engine.health().generated()).isEqualTo(101);assertThat(engine.health().status()).isEqualTo("healthy");
        verify(source).lock(first,false);verify(source).lock(last,false);verify(manager,times(2)).commit(any());verify(devices,never()).findAll();
    }
    @Test void failedBatchRetainsItsCursorAndRollsBack(){
        var ids=List.of(UUID.randomUUID());when(source.next(null,false)).thenReturn(ids);when(devices.findDirectoryRows(ids)).thenThrow(new IllegalStateException("fixture failure"));
        engine.scheduledScan();engine.scheduledScan();assertThat(engine.health().status()).isEqualTo("failed");
        verify(source,times(2)).next(null,false);verify(manager,times(2)).rollback(any());verify(manager,never()).commit(any());
    }
}
