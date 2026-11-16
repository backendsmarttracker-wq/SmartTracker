package com.trackpro.ai.insight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.ai.FleetToolRegistry;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceAlertRepository;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.MaintenanceRepository;
import com.trackpro.repository.TelemetryEventRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

class FleetInsightEngineTest {
    @Test
    void updatesOneOpenOfflineInsightInsteadOfCreatingDuplicates() {
        FleetInsightRepository insights=mock(FleetInsightRepository.class);
        DeviceRepository devices=mock(DeviceRepository.class);
        TelemetryEventRepository telemetry=mock(TelemetryEventRepository.class);
        DeviceAlertRepository alerts=mock(DeviceAlertRepository.class);
        MaintenanceRepository maintenance=mock(MaintenanceRepository.class);
        UUID userId=UUID.randomUUID(), deviceId=UUID.randomUUID();
        DeviceEntity device=mock(DeviceEntity.class);
        when(device.getId()).thenReturn(deviceId); when(device.getName()).thenReturn("Truck 14");
        when(telemetry.findTopByDeviceIdOrderByReceivedAtDesc(deviceId)).thenReturn(Optional.empty());
        when(alerts.findForFleetBetween(eq(userId), eq(null), any(), any(), any())).thenReturn(List.of());
        when(maintenance.findByCreatedByIdAndOrganisationIsNullOrderByCreatedAtDesc(eq(userId), any(Pageable.class)))
                .thenReturn(Page.empty());
        when(insights.findForScope(eq(userId), eq(null), any(Pageable.class))).thenReturn(List.of());
        AtomicReference<FleetInsight> saved=new AtomicReference<>();
        when(insights.findOpen(any(),eq(userId),eq(null))).thenAnswer(ignored -> Optional.ofNullable(saved.get()));
        when(insights.save(any())).thenAnswer(invocation -> { FleetInsight value=invocation.getArgument(0); saved.set(value); return value; });
        var source=mock(InsightScanSource.class);
        var licences=mock(com.trackpro.licensing.DeviceLicenceGate.class);
        when(licences.permitted(org.mockito.ArgumentMatchers.anyCollection(),any())).thenReturn(java.util.Set.of(deviceId));
        when(devices.findDirectoryRows(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(List.of(device));
        var owner=mock(com.trackpro.model.UserEntity.class);when(owner.getId()).thenReturn(userId);when(device.getOwner()).thenReturn(owner);
        FleetInsightEngine engine=new FleetInsightEngine(insights,devices,telemetry,alerts,maintenance,new ObjectMapper(),30,6,24,120,
                source,licences,mock(com.trackpro.security.AccountTree.class),mock(org.springframework.transaction.PlatformTransactionManager.class));
        FleetToolRegistry.FleetScope scope=new FleetToolRegistry.FleetScope(userId,null,"Owner",List.of(device));

        FleetInsightEngine.ScanResult first=engine.scan(scope);
        FleetInsightEngine.ScanResult second=engine.scan(scope);

        assertThat(first.generated()).isEqualTo(1);
        assertThat(second.generated()).isZero();
        assertThat(second.duplicatesSuppressed()).isEqualTo(1);
        assertThat(saved.get().getSeverity()).isEqualTo("CRITICAL");
    }
}
