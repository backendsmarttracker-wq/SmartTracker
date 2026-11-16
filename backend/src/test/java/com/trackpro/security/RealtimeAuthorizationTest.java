package com.trackpro.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.service.WorkspaceAccessService;
import io.jsonwebtoken.Jwts;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.messaging.*;
import org.springframework.messaging.simp.*;
import org.springframework.messaging.simp.stomp.*;
import org.springframework.messaging.support.*;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class RealtimeAuthorizationTest {
    final JwtService jwt=mock(JwtService.class);final WorkspaceAccessService access=mock(WorkspaceAccessService.class);final DeviceRepository devices=mock(DeviceRepository.class);final UserRepository users=mock(UserRepository.class);
    final RealtimeFleetAccess fleet=mock(RealtimeFleetAccess.class);
    final RealtimeAuthorization authorization=new RealtimeAuthorization(jwt,access,new ObjectMapper(),fleet);
    final MessageChannel channel=mock(MessageChannel.class);final UUID userId=UUID.randomUUID(),orgId=UUID.randomUUID(),own=UUID.randomUUID(),foreign=UUID.randomUUID();
    WorkspaceAccessService.Snapshot snapshot(long version,String permission,String role){return new WorkspaceAccessService.Snapshot(userId,"qa@example.test",List.of(role),version,Map.of("control",permission,"video",permission));}
    @BeforeEach void prepare(){
        var claims=Jwts.claims().subject(userId.toString()).add("version",0).build();when(jwt.parseSocketTicket("ticket")).thenReturn(claims);when(jwt.subjectAsUserId(claims)).thenReturn(userId);when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(0,"READ","ADMIN")));
        when(fleet.device(userId,own,"control")).thenReturn(true);when(fleet.deviceEvent(eq(userId),eq(own),eq("control"),nullable(java.time.Instant.class))).thenReturn(true);
        var user=new UserEntity();user.setId(userId);var org=new OrganisationEntity();org.setId(orgId);user.setOrganisation(org);when(users.findById(userId)).thenReturn(Optional.of(user));when(devices.findByIdAndOwnerOrOrganisation(own,userId,orgId)).thenReturn(Optional.of(new DeviceEntity()));
    }
    Message<byte[]> inbound(StompCommand command,String destination,boolean ticket){var headers=StompHeaderAccessor.create(command);headers.setSessionId("session");if(destination!=null)headers.setDestination(destination);if(ticket)headers.setNativeHeader("authorization","Bearer ticket");headers.setLeaveMutable(true);return MessageBuilder.createMessage(new byte[0],headers.getMessageHeaders());}
    void connect(){authorization.inbound().preSend(inbound(StompCommand.CONNECT,null,true),channel);}
    Message<byte[]> delivery(UUID deviceId){var headers=SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);headers.setSessionId("session");headers.setDestination("/topic/telemetry");return MessageBuilder.createMessage(("{\"deviceId\":\""+deviceId+"\"}").getBytes(StandardCharsets.UTF_8),headers.getMessageHeaders());}
    Message<byte[]> frame(String destination,String body){var headers=SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);headers.setSessionId("session");headers.setDestination(destination);return MessageBuilder.createMessage(body.getBytes(StandardCharsets.UTF_8),headers.getMessageHeaders());}
    @Test void existingMobileApiCredentialRetainsScopedAndRevocableDelivery(){
        var claims=Jwts.claims().subject(userId.toString()).build();
        when(jwt.parseSocketTicket("ticket")).thenThrow(new io.jsonwebtoken.JwtException("Not a socket ticket"));
        when(jwt.parseAndValidate("ticket")).thenReturn(claims);when(jwt.subjectAsUserId(claims)).thenReturn(userId);
        var headers=StompHeaderAccessor.create(StompCommand.CONNECT);headers.setSessionId("session");headers.setNativeHeader("Authorization","Bearer ticket");headers.setLeaveMutable(true);
        authorization.inbound().preSend(MessageBuilder.createMessage(new byte[0],headers.getMessageHeaders()),channel);
        assertNotNull(authorization.outbound().preSend(delivery(own),channel));assertNull(authorization.outbound().preSend(delivery(foreign),channel));
        when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(1,"READ","ADMIN")));assertNull(authorization.outbound().preSend(delivery(own),channel));
    }
    @Test void invalidMobileCredentialIsStillRejected(){
        when(jwt.parseSocketTicket("ticket")).thenThrow(new io.jsonwebtoken.JwtException("Not a socket ticket"));
        when(jwt.parseAndValidate("ticket")).thenThrow(new io.jsonwebtoken.JwtException("Invalid or expired credential"));
        assertThrows(AccessDeniedException.class,()->connect());
    }
    @Test void anonymousConnectAndSubscribeAreDenied(){assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.CONNECT,null,false),channel));assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/telemetry",false),channel));}
    @Test void globalDeliveryIsFilteredByVehicleAccess(){connect();assertNotNull(authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/telemetry",false),channel));assertNotNull(authorization.outbound().preSend(delivery(own),channel));assertNull(authorization.outbound().preSend(delivery(foreign),channel));}
    @Test void deviceSubscriptionsAndAdminChannelsCannotBypassScope(){connect();assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/devices/"+foreign+"/fuel",false),channel));assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/admin/device-activation",false),channel));assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SEND,"/topic/telemetry",false),channel));}
    @Test void disablingModuleOrRevokingSessionStopsExistingDelivery(){connect();when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(0,"NONE","ADMIN")));assertNull(authorization.outbound().preSend(delivery(own),channel));when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(1,"READ","ADMIN")));assertNull(authorization.outbound().preSend(delivery(own),channel));}
    @Test void rootMayReadLicensedFleetAndDisconnectRemovesAccess(){when(fleet.deviceEvent(userId,foreign,"control",null)).thenReturn(true);when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(0,"WRITE","SUPER_ADMIN")));connect();assertNotNull(authorization.outbound().preSend(delivery(foreign),channel));assertNotNull(authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/admin/device-activation",false),channel));authorization.disconnected("session");assertNull(authorization.outbound().preSend(delivery(foreign),channel));}
    @Test void rootHasNoOperationalDeliveryBypassWhenLicenceIsMissing(){when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(0,"WRITE","SUPER_ADMIN")));when(fleet.deviceEvent(userId,own,"control",null)).thenReturn(false);connect();assertNull(authorization.outbound().preSend(delivery(own),channel));}
    @Test void deviceDestinationCannotDeliverAnotherDevicesPayload(){connect();assertNull(authorization.outbound().preSend(frame("/topic/devices/"+own+"/telemetry","{\"deviceId\":\""+foreign+"\"}"),channel));}
    @Test void deliveryChecksCaptureTimeRatherThanReceiptTime(){
        connect();String at="2026-11-14T12:00:00Z";
        var message=frame("/topic/telemetry","{\"deviceId\":\""+own+"\",\"eventTime\":\""+at+"\",\"receivedAt\":\"2026-11-15T12:00:00Z\"}");
        assertNotNull(authorization.outbound().preSend(message,channel));
        verify(fleet).deviceEvent(userId,own,"control",java.time.Instant.parse(at));
        assertNull(authorization.outbound().preSend(frame("/topic/telemetry","{\"deviceId\":\""+own+"\",\"eventTime\":\"invalid\"}"),channel));
    }
    @Test void fuelAlertsRequireFuelPermissionAndLicenceOnGlobalAndDeviceTopics(){
        when(access.snapshot(userId)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(userId,"qa@example.test",List.of("ADMIN"),0,Map.of("control","READ","fuel","READ"))));connect();
        String body="{\"deviceId\":\""+own+"\",\"alertType\":\"FUEL_DRAIN\"}";
        assertNull(authorization.outbound().preSend(frame("/topic/alerts",body),channel));assertNull(authorization.outbound().preSend(frame("/topic/devices/"+own+"/alerts",body),channel));
        when(fleet.deviceEvent(userId,own,"fuel",null)).thenReturn(true);assertNotNull(authorization.outbound().preSend(frame("/topic/alerts",body),channel));
        when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(0,"READ","ADMIN")));assertNull(authorization.outbound().preSend(frame("/topic/alerts",body),channel));
    }
}
