package com.trackpro.service;

import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.TrackProUserPrincipal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class OperationalReportServiceTest {
    private final DeviceRepository devices=mock(DeviceRepository.class);
    private final UserRepository users=mock(UserRepository.class);
    private final DashcamEventRepository events=mock(DashcamEventRepository.class);
    private final MaintenanceRepository maintenance=mock(MaintenanceRepository.class);
    private final SmsAuditLogRepository sms=mock(SmsAuditLogRepository.class);
    private final MaintenanceWorkspaceService workOrders=mock(MaintenanceWorkspaceService.class);
    private final FleetReadScope scope=mock(FleetReadScope.class);
    private final OperationalReportService service=new OperationalReportService(scope,users,events,maintenance,sms,workOrders);
    private final UUID userId=UUID.randomUUID(),orgId=UUID.randomUUID();
    private final Instant from=Instant.parse("2026-11-10T00:00:00Z"),to=from.plusSeconds(3600);
    private DeviceEntity camera;
    @BeforeEach void prepare(){
        var principal=new TrackProUserPrincipal(userId,"user@example.test","",true,List.of("USER"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));
        var org=new OrganisationEntity();org.setId(orgId);var user=new UserEntity();user.setId(userId);user.setOrganisation(org);when(users.findById(userId)).thenReturn(Optional.of(user));
        camera=new DeviceEntity();camera.setId(UUID.randomUUID());camera.setDeviceType("Dashcam");camera.setOrganisation(org);camera.setImei("123456789012345");camera.setName("Front camera");camera.setVehiclePlate("SMK 589 LA");
        when(scope.devices(null,"video","cameras")).thenReturn(List.of(camera));when(scope.devices(null,"reports","all")).thenReturn(List.of(camera));
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void attentionIncludesEarlierOverdueWorkAndUsesDueStatus(){
        var item=new MaintenanceRecord();item.setTask("Service");item.setStatus("PENDING");item.setDueDate(java.time.LocalDate.now(java.time.ZoneId.of("Africa/Lagos")).minusDays(2));
        when(workOrders.report(from,to,null,true)).thenReturn(List.of(new com.trackpro.controller.MaintenanceController.MaintenanceDto(UUID.randomUUID(),null,orgId,null,item.getTask(),item.getStatus(),item.getDueDate(),null,null,null,Instant.now())));
        var row=service.rows("maintenance-due",from,to,null).get(0);assertEquals("OVERDUE",row.get("status"));assertEquals(-2L,row.get("daysUntilDue"));assertEquals("PENDING",row.get("workOrderStatus"));
    }
    @Test void aggregatesCameraEventsAndPreservesPendingClips(){
        var first=new DashcamEvent();first.setDevice(camera);first.setSeverity("CRITICAL");first.setClipUrl("https://example.test/clip.mp4");var second=new DashcamEvent();second.setDevice(camera);
        var totals=mock(DashcamEventRepository.VideoTotals.class);when(totals.getDeviceId()).thenReturn(camera.getId());when(totals.getEventCount()).thenReturn(2L);when(totals.getCriticalCount()).thenReturn(1L);when(totals.getAvailableClips()).thenReturn(1L);when(totals.getPendingClips()).thenReturn(1L);
        when(events.reportAnalytics(List.of(camera.getId()),from,to)).thenReturn(List.of(totals));
        var row=service.rows("video-analytics",from,to,null).get(0);assertEquals(2L,row.get("eventCount"));assertEquals(1L,row.get("criticalCount"));assertEquals(1L,row.get("availableClips"));assertEquals(1L,row.get("pendingClips"));
    }
    @Test void foreignTenantCannotExpandCameraOrSmsAccess(){
        var foreign=List.of(UUID.randomUUID());assertTrue(service.rows("video-events",from,to,foreign).isEmpty());assertTrue(service.rows("sms-delivery",from,to,foreign).isEmpty());verifyNoInteractions(events,sms);
    }
    @Test void normalSmsReportUsesOnlyAccessibleDeviceIdentifiers(){
        var message=new SmsAuditLog();message.setId(UUID.randomUUID());message.setRelatedImei(camera.getImei());message.setStatus("DELIVERED");
        when(sms.findForReport(eq(List.of(camera.getImei())),eq(false),eq(from),eq(to),any(Pageable.class))).thenReturn(List.of(message));
        var row=service.rows("sms-delivery",from,to,null).get(0);assertEquals(camera.getId(),row.get("deviceId"));assertEquals("DELIVERED",row.get("status"));assertFalse(row.containsKey("messageBody"));verify(sms,never()).findBySentAtGreaterThanEqualAndSentAtLessThanOrderBySentAtDesc(any(),any());
    }
    @Test void maintenanceQueryReceivesExplicitIdentityAndTenantScope(){
        when(workOrders.report(from,to,null,false)).thenReturn(List.of());assertTrue(service.rows("maintenance-history",from,to,null).isEmpty());verify(workOrders).report(from,to,null,false);verifyNoInteractions(devices,maintenance);
    }
}
