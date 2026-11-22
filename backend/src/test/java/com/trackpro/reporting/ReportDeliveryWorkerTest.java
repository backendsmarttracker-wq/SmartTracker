package com.trackpro.reporting;

import com.trackpro.service.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ReportDeliveryWorkerTest {
    final ReportScheduleService schedules=mock(ReportScheduleService.class);
    final FleetReportCatalog reports=mock(FleetReportCatalog.class);
    final ResendEmailClient email=mock(ResendEmailClient.class);
    final ReportDeliveryWorker worker=new ReportDeliveryWorker(schedules,reports,email,1024,"https://app.example.test/");
    final UUID id=UUID.randomUUID();
    ReportScheduleService.Work work(String channel,List<String> delivered,ReportScheduleService.Artifact artifact) {return work(channel,delivered,artifact,1,List.of("a@example.test","b@example.test"),List.of("c@example.test"),List.of("d@example.test"));}
    ReportScheduleService.Work work(String channel,List<String> delivered,ReportScheduleService.Artifact artifact,int attempt,List<String> to,List<String> cc,List<String> bcc) {
        var access=new WorkspaceAccessService.Snapshot(UUID.randomUUID(),"qa@example.test",List.of("ADMIN"),0,Map.of("reports","WRITE","maintenance","WRITE"));
        var config=new ReportScheduleService.Configuration("reports","Service report","maintenance-history","Africa/Nairobi",7,"csv",channel,to,null,to,cc,bcc);
        return new ReportScheduleService.Work(id,UUID.randomUUID(),access.userId(),UUID.randomUUID(),config,Instant.parse("2026-11-01T00:00:00Z"),Instant.parse("2026-11-08T00:00:00Z"),delivered,access,attempt,artifact,12);
    }
    ReportScheduleService.Artifact file(int bytes){return new ReportScheduleService.Artifact("report.csv","text/csv; charset=utf-8",new byte[bytes]);}
    void ready(ReportScheduleService.Work work,boolean configured){when(schedules.claim(eq(id),any())).thenReturn(Optional.of(work));when(schedules.mayDeliver(work)).thenReturn(true);when(schedules.emailConfigured()).thenReturn(configured);when(reports.definition("maintenance-history")).thenReturn(new FuelReportService.Definition("maintenance-history","Maintenance history","",List.of()));}
    @SuppressWarnings("unchecked") List<ReportScheduleService.Delivery> recorded(ReportScheduleService.Work work){var captor=ArgumentCaptor.forClass(List.class);verify(schedules).deliveries(eq(work),captor.capture(),any());return captor.getValue();}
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
    @Test void sendsOneMessageToToCcAndBccWithScheduleReportPeriodAndZone() {
        var work=work("EMAIL",List.of(),file(10));ready(work,true);when(email.sendMessage(any(),anyString())).thenReturn("msg_1");worker.process(id);
        var message=ArgumentCaptor.forClass(ResendEmailClient.Message.class);verify(email).sendMessage(message.capture(),startsWith("report-"+id));
        assertEquals(List.of("a@example.test","b@example.test"),message.getValue().to());assertEquals(List.of("c@example.test"),message.getValue().cc());assertEquals(List.of("d@example.test"),message.getValue().bcc());
        assertEquals("Service report · Maintenance history · 1 Nov 2026 – 8 Nov 2026",message.getValue().subject());
        assertTrue(message.getValue().text().contains("Africa/Nairobi"));assertTrue(message.getValue().text().contains("1 Nov 2026, 03:00 – 8 Nov 2026, 03:00"),message.getValue().text());
        assertEquals(1,message.getValue().attachments().size());assertEquals("text/csv",message.getValue().attachments().get(0).contentType());
        var results=recorded(work);assertEquals(4,results.size());assertTrue(results.stream().allMatch(result->result.status().equals("SENT")&&"msg_1".equals(result.messageId())));
        assertEquals(List.of("TO","TO","CC","BCC"),results.stream().map(ReportScheduleService.Delivery::field).toList());
        verify(schedules).deliveries(eq(work),anyList(),eq("msg_1"));verify(schedules).finish(work,"COMPLETED",null);verify(reports,never()).rows(any(),any(),any(),any(),any());
    }
    @Test void recoveryReusesFileAndDoesNotResendAcceptedRecipients() {
        var work=work("EMAIL",List.of("a@example.test","B@example.test"),file(10));ready(work,true);when(email.sendMessage(any(),anyString())).thenReturn("msg_2");worker.process(id);
        verify(reports,never()).rows(any(),any(),any(),any(),any());
        var message=ArgumentCaptor.forClass(ResendEmailClient.Message.class);verify(email).sendMessage(message.capture(),anyString());
        assertEquals(List.of("c@example.test"),message.getValue().to(),"Cc moves up when every To was already accepted");assertTrue(message.getValue().cc().isEmpty());assertEquals(List.of("d@example.test"),message.getValue().bcc());
        verify(schedules).finish(work,"COMPLETED",null);
    }
    @Test void everyoneAlreadyAcceptedCompletesWithoutSending() {
        var work=work("EMAIL",List.of("a@example.test","b@example.test","c@example.test","d@example.test"),file(10));ready(work,true);worker.process(id);
        verify(email,never()).sendMessage(any(),anyString());verify(schedules).finish(work,"COMPLETED",null);
    }
    @Test void providerNotConfiguredKeepsTheFileInAppAndRecordsSkippedRecipients() {
        var work=work("EMAIL",List.of(),file(10));ready(work,false);worker.process(id);
        verify(email,never()).sendMessage(any(),anyString());
        assertTrue(recorded(work).stream().allMatch(result->result.status().equals("SKIPPED")));
        verify(schedules).finish(eq(work),eq("PARTIAL"),isNull(),contains("not set up"));
    }
    @Test void transientProviderFailureIsRetriedWithBackoffUntilTheAttemptLimit() {
        var work=work("EMAIL",List.of(),file(10));ready(work,true);
        when(email.sendMessage(any(),anyString())).thenThrow(new ResendEmailClient.ProviderException("Email provider rejected the message (HTTP 503)",true,503,null));
        var before=Instant.now();worker.process(id);
        verify(schedules).retryLater(eq(work),contains("503"),argThat(at->at.isAfter(before.plusSeconds(100))));
        assertTrue(recorded(work).stream().allMatch(result->result.status().equals("RETRYING")));
        verify(schedules,never()).finish(any(),anyString(),any());verify(schedules,never()).finish(any(),anyString(),any(),any());
        var last=work("EMAIL",List.of(),file(10),3,List.of("a@example.test"),List.of(),List.of());reset(schedules);ready(last,true);worker.process(id);
        verify(schedules,never()).retryLater(any(),any(),any());verify(schedules).finish(eq(last),eq("PARTIAL"),isNull(),contains("503"));
        assertTrue(recorded(last).stream().allMatch(result->result.status().equals("FAILED")&&result.error().contains("503")));
    }
    @Test void permanentRejectionFailsRecipientsWithoutRetry() {
        var work=work("EMAIL",List.of(),file(10));ready(work,true);
        when(email.sendMessage(any(),anyString())).thenThrow(new ResendEmailClient.ProviderException("Email provider rejected the message (HTTP 422)",false,422,null));worker.process(id);
        verify(schedules,never()).retryLater(any(),any(),any());verify(schedules).finish(eq(work),eq("PARTIAL"),isNull(),contains("422"));
    }
    @Test void largeFilesAreLinkedFromTheRunHistoryInsteadOfAttached() {
        var work=work("EMAIL",List.of(),file(4096));ready(work,true);when(email.sendMessage(any(),anyString())).thenReturn("msg_3");worker.process(id);
        var message=ArgumentCaptor.forClass(ResendEmailClient.Message.class);verify(email).sendMessage(message.capture(),anyString());
        assertTrue(message.getValue().attachments().isEmpty());assertTrue(message.getValue().text().contains("https://app.example.test/app/reports/schedules"));assertTrue(message.getValue().html().contains("<a href=\"https://app.example.test/app/reports/schedules\">"));
    }
    @Test void noClaimDoesNotGenerateOrSendAnything() {
        when(schedules.claim(eq(id),any())).thenReturn(Optional.empty());worker.process(id);verifyNoInteractions(reports,email);
    }
}
