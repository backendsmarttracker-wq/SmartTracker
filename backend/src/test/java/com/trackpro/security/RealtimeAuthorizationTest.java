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
    static final RealtimeFleetAccess.DeviceGrant ALLOWED=new RealtimeFleetAccess.DeviceGrant(true,null,true);
    final RealtimeAuthorization authorization=new RealtimeAuthorization(jwt,access,new ObjectMapper(),fleet);
    final MessageChannel channel=mock(MessageChannel.class);final UUID userId=UUID.randomUUID(),orgId=UUID.randomUUID(),own=UUID.randomUUID(),foreign=UUID.randomUUID();
    WorkspaceAccessService.Snapshot snapshot(long version,String permission,String role){return new WorkspaceAccessService.Snapshot(userId,"qa@example.test",List.of(role),version,Map.of("control",permission,"video",permission));}
    @BeforeEach void prepare(){
        var claims=Jwts.claims().subject(userId.toString()).add("version",0).build();when(jwt.parseSocketTicket("ticket")).thenReturn(claims);when(jwt.subjectAsUserId(claims)).thenReturn(userId);when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(0,"READ","ADMIN")));
        when(fleet.device(userId,own,"control")).thenReturn(true);when(fleet.deviceGrant(userId,own,"control")).thenReturn(ALLOWED);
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
    @Test void fleetWideTopicsAreRootOnlyAndAccountTopicsNeedAccountAccess(){
        connect();
        for(String topic:List.of("/topic/telemetry","/topic/alerts","/topic/locations"))
            assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,topic,false),channel),"A tenant cannot subscribe to "+topic);
        when(fleet.organisation(userId,orgId)).thenReturn(true);
        assertNotNull(authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/accounts/"+orgId+"/telemetry",false),channel));
        assertNotNull(authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/accounts/"+orgId+"/alerts",false),channel));
        UUID other=UUID.randomUUID();
        assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/accounts/"+other+"/telemetry",false),channel));
        assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/accounts/"+orgId+"/commands",false),channel));
        assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/anything",false),channel));
        assertNotNull(authorization.outbound().preSend(frame("/topic/accounts/"+orgId+"/telemetry","{\"deviceId\":\""+own+"\"}"),channel));
        assertNull(authorization.outbound().preSend(frame("/topic/accounts/"+orgId+"/telemetry","{\"deviceId\":\""+foreign+"\"}"),channel),"Deliveries are still checked per device");
    }
    @Test void deviceTopicsNeedDeviceAccess(){
        connect();
        assertNotNull(authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/devices/"+own+"/telemetry",false),channel));
        assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/devices/"+foreign+"/telemetry",false),channel));
    }
    @Test void globalDeliveryIsFilteredByVehicleAccess(){when(fleet.global(userId)).thenReturn(true);connect();assertNotNull(authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/telemetry",false),channel));assertNotNull(authorization.outbound().preSend(delivery(own),channel));assertNull(authorization.outbound().preSend(delivery(foreign),channel));}
    @Test void deviceSubscriptionsAndAdminChannelsCannotBypassScope(){connect();assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/devices/"+foreign+"/fuel",false),channel));assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/admin/device-activation",false),channel));assertThrows(AccessDeniedException.class,()->authorization.inbound().preSend(inbound(StompCommand.SEND,"/topic/telemetry",false),channel));}
    @Test void disablingModuleOrRevokingSessionStopsExistingDelivery(){connect();when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(0,"NONE","ADMIN")));assertNull(authorization.outbound().preSend(delivery(own),channel));when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(1,"READ","ADMIN")));assertNull(authorization.outbound().preSend(delivery(own),channel));}
    @Test void rootMayReadLicensedFleetAndDisconnectRemovesAccess(){when(fleet.deviceGrant(userId,foreign,"control")).thenReturn(ALLOWED);when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(0,"WRITE","SUPER_ADMIN")));connect();assertNotNull(authorization.outbound().preSend(delivery(foreign),channel));assertNotNull(authorization.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/admin/device-activation",false),channel));authorization.disconnected("session");assertNull(authorization.outbound().preSend(delivery(foreign),channel));}
    @Test void rootHasNoOperationalDeliveryBypassWhenLicenceIsMissing(){when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(0,"WRITE","SUPER_ADMIN")));when(fleet.deviceGrant(userId,own,"control")).thenReturn(new RealtimeFleetAccess.DeviceGrant(true,null,false));connect();assertNull(authorization.outbound().preSend(delivery(own),channel));}
    @Test void deviceDestinationCannotDeliverAnotherDevicesPayload(){connect();assertNull(authorization.outbound().preSend(frame("/topic/devices/"+own+"/telemetry","{\"deviceId\":\""+foreign+"\"}"),channel));}
    @Test void deliveryChecksCaptureTimeRatherThanReceiptTime(){
        String at="2026-11-14T12:00:00Z";when(fleet.deviceGrant(userId,own,"control")).thenReturn(new RealtimeFleetAccess.DeviceGrant(true,java.time.Instant.parse(at),true));connect();
        assertNotNull(authorization.outbound().preSend(frame("/topic/telemetry","{\"deviceId\":\""+own+"\",\"eventTime\":\""+at+"\",\"receivedAt\":\"2026-11-15T12:00:00Z\"}"),channel));
        assertNull(authorization.outbound().preSend(frame("/topic/telemetry","{\"deviceId\":\""+own+"\",\"eventTime\":\"2026-11-14T11:59:59Z\",\"receivedAt\":\"2026-11-15T12:00:00Z\"}"),channel),"A capture before the ownership boundary is refused even when received after it");
        assertNull(authorization.outbound().preSend(frame("/topic/telemetry","{\"deviceId\":\""+own+"\",\"eventTime\":\"invalid\"}"),channel));
    }
    @Test void fuelAlertsRequireFuelPermissionAndLicenceOnGlobalAndDeviceTopics(){
        when(access.snapshot(userId)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(userId,"qa@example.test",List.of("ADMIN"),0,Map.of("control","READ","fuel","READ"))));connect();
        String body="{\"deviceId\":\""+own+"\",\"alertType\":\"FUEL_DRAIN\"}";
        assertNull(authorization.outbound().preSend(frame("/topic/alerts",body),channel));assertNull(authorization.outbound().preSend(frame("/topic/devices/"+own+"/alerts",body),channel));
        when(fleet.deviceGrant(userId,own,"fuel")).thenReturn(ALLOWED);assertNotNull(authorization.outbound().preSend(frame("/topic/alerts",body),channel));
        when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(0,"READ","ADMIN")));assertNull(authorization.outbound().preSend(frame("/topic/alerts",body),channel));
    }

    static final class TestClock extends java.time.Clock{
        long millis=1_000_000;
        @Override public java.time.ZoneId getZone(){return java.time.ZoneOffset.UTC;}
        @Override public java.time.Clock withZone(java.time.ZoneId zone){return this;}
        @Override public java.time.Instant instant(){return java.time.Instant.ofEpochMilli(millis);}
    }
    @Test void deliveriesReuseDecisionsBrieflyAndRecheckAfterTheCachePeriod(){
        var clock=new TestClock();var cached=new RealtimeAuthorization(jwt,access,new ObjectMapper(),fleet,java.time.Duration.ofSeconds(5),clock);
        cached.inbound().preSend(inbound(StompCommand.CONNECT,null,true),channel);
        for(int i=0;i<20;i++)assertNotNull(cached.outbound().preSend(delivery(own),channel));
        verify(fleet,times(1)).deviceGrant(userId,own,"control");
        verify(access,times(2)).snapshot(userId); // once at CONNECT (always fresh), once for the cached delivery decision
        when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(1,"READ","ADMIN")));
        clock.millis+=4_999;assertNotNull(cached.outbound().preSend(delivery(own),channel),"Within the bounded cache period");
        clock.millis+=1;assertNull(cached.outbound().preSend(delivery(own),channel),"A revoked session stops receiving once the period ends");
    }
    @Test void cachedGrantsStillApplyTheBoundaryToEveryMessageAndSubscriptionsAreAlwaysFresh(){
        var clock=new TestClock();var cached=new RealtimeAuthorization(jwt,access,new ObjectMapper(),fleet,java.time.Duration.ofSeconds(5),clock);
        String at="2026-11-14T12:00:00Z";when(fleet.deviceGrant(userId,own,"control")).thenReturn(new RealtimeFleetAccess.DeviceGrant(true,java.time.Instant.parse(at),true));
        cached.inbound().preSend(inbound(StompCommand.CONNECT,null,true),channel);
        assertNotNull(cached.outbound().preSend(frame("/topic/telemetry","{\"deviceId\":\""+own+"\",\"eventTime\":\""+at+"\"}"),channel));
        assertNull(cached.outbound().preSend(frame("/topic/telemetry","{\"deviceId\":\""+own+"\",\"eventTime\":\"2026-11-14T11:00:00Z\"}"),channel));
        assertNull(cached.outbound().preSend(frame("/topic/telemetry","{\"deviceId\":\""+own+"\"}"),channel),"No capture time cannot pass a boundary");
        verify(fleet,times(1)).deviceGrant(userId,own,"control");
        when(access.snapshot(userId)).thenReturn(Optional.of(snapshot(0,"NONE","ADMIN")));
        assertThrows(AccessDeniedException.class,()->cached.inbound().preSend(inbound(StompCommand.SUBSCRIBE,"/topic/devices/"+own+"/telemetry",false),channel));
    }
    @Test void cachePeriodIsBounded(){
        assertThrows(IllegalArgumentException.class,()->new RealtimeAuthorization(jwt,access,new ObjectMapper(),fleet,java.time.Duration.ofSeconds(31),new TestClock()));
    }
}
