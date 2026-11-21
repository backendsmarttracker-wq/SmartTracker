package com.trackpro.reporting;

import com.trackpro.service.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ReportDeliveryWorkerTest {
    final ReportScheduleService schedules=mock(ReportScheduleService.class);
    final FleetReportCatalog reports=mock(FleetReportCatalog.class);
    final ResendEmailClient email=mock(ResendEmailClient.class);
    final ReportDeliveryWorker worker=new ReportDeliveryWorker(schedules,reports,email);
    final UUID id=UUID.randomUUID();
    ReportScheduleService.Work work(String channel,List<String> delivered,ReportScheduleService.Artifact artifact) {
        var access=new WorkspaceAccessService.Snapshot(UUID.randomUUID(),"qa@example.test",List.of("ADMIN"),0,Map.of("reports","WRITE","maintenance","WRITE"));
        var config=new ReportScheduleService.Configuration("reports","Service report","maintenance-history","Africa/Nairobi",7,"csv",channel,List.of("a@example.test","b@example.test"),null);
        return new ReportScheduleService.Work(id,UUID.randomUUID(),access.userId(),UUID.randomUUID(),config,Instant.parse("2026-11-01T00:00:00Z"),Instant.parse("2026-11-08T00:00:00Z"),delivered,access,1,artifact,0);
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void generatesInAppCsvWithoutContactingEmailAndRestoresContext() {
        var work=work("IN_APP",List.of(),null);when(schedules.claim(eq(id),any())).thenReturn(Optional.of(work));when(schedules.mayDeliver(work)).thenReturn(true);
        when(reports.definition("maintenance-history")).thenReturn(new FuelReportService.Definition("maintenance-history","Service report","",List.of(new FuelReportService.Column("vehicle","Vehicle",false))));
        when(reports.rows(anyString(),any(),any(),isNull(),any())).thenReturn(List.of(Map.of("vehicle","SMK 589 LA")));
        var before=SecurityContextHolder.getContext();worker.process(id);
        verify(schedules).artifact(eq(work),endsWith(".csv"),startsWith("text/csv"),argThat(bytes->new String(bytes,java.nio.charset.StandardCharsets.UTF_8).contains("SMK 589 LA")),eq(1));
        verify(schedules).finish(work,"COMPLETED",null);verifyNoInteractions(email);assertSame(before,SecurityContextHolder.getContext());
    }
    @Test void accessRevocationCancelsBeforeReadingData() {
        var work=work("IN_APP",List.of(),null);when(schedules.claim(eq(id),any())).thenReturn(Optional.of(work));when(schedules.mayDeliver(work)).thenReturn(false);worker.process(id);
        verify(schedules).finish(eq(work),eq("CANCELLED"),anyString());verifyNoInteractions(reports,email);
    }
    @Test void recoveryReusesFileAndSkipsPreviouslyDeliveredRecipient() {
        var work=work("EMAIL",List.of("a@example.test"),new ReportScheduleService.Artifact("report.csv","text/csv",new byte[]{1,2}));
        when(schedules.claim(eq(id),any())).thenReturn(Optional.of(work));when(schedules.mayDeliver(work)).thenReturn(true);when(schedules.emailConfigured()).thenReturn(true);worker.process(id);
        verifyNoInteractions(reports);verify(email).sendScheduledReport(eq("b@example.test"),any(),anyString(),anyString(),anyString(),startsWith("report-"+id));
        verify(email,never()).sendScheduledReport(eq("a@example.test"),any(),anyString(),anyString(),anyString(),anyString());verify(schedules).delivered(work,"b@example.test");verify(schedules).finish(work,"COMPLETED",null);
    }
    @Test void noClaimDoesNotGenerateOrSendAnything() {
        when(schedules.claim(eq(id),any())).thenReturn(Optional.empty());worker.process(id);verifyNoInteractions(reports,email);
    }
}
