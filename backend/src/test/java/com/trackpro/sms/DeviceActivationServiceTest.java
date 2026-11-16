package com.trackpro.sms;

import com.trackpro.config.SmsProperties;
import com.trackpro.model.*;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.sms.dto.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class DeviceActivationServiceTest {
    final SmsService sms=mock(SmsService.class);final DeviceRepository devices=mock(DeviceRepository.class);
    final StringRedisTemplate redis=mock(StringRedisTemplate.class);final SimpMessagingTemplate socket=mock(SimpMessagingTemplate.class);
    final InboundSmsParser parser=mock(InboundSmsParser.class);final DeviceCommandBuilder commands=mock(DeviceCommandBuilder.class);
    final DeviceActivationService activation=new DeviceActivationService(sms,devices,redis,socket,parser,new SmsProperties(),new SmsPhoneNumberNormalizer(),commands);
    DeviceEntity device(){var d=new DeviceEntity();d.setId(UUID.randomUUID());d.setImei("990000000000001");d.setSimNumber("+2348000000000");return d;}
    @Test void transferDuringAsyncDelayCancelsBeforeSendingAndCannotMergeOldOwnership(){
        var snapshot=device();var current=device();current.setId(snapshot.getId());var account=new OrganisationEntity();account.setId(UUID.randomUUID());current.setOrganisation(account);
        when(commands.buildActivationCommands(snapshot)).thenReturn(List.of("fixture-status"));when(devices.findById(snapshot.getId())).thenReturn(Optional.of(current));
        activation.initiateCheck(snapshot);verifyNoInteractions(sms,redis,socket);verify(devices,never()).save(any());
        verify(devices,never()).recordActivationPending(any(),any(),any(),any(),anyBoolean(),anyBoolean());
    }
    @Test void failedProviderSubmissionCannotBeMarkedAsSuccessfullyPending(){
        var d=device();when(commands.buildActivationCommands(d)).thenReturn(List.of("fixture-status"));when(devices.findById(d.getId())).thenReturn(Optional.of(d));
        @SuppressWarnings("unchecked") org.springframework.data.redis.core.ValueOperations<String,String> pending=mock(org.springframework.data.redis.core.ValueOperations.class);when(redis.opsForValue()).thenReturn(pending);
        when(sms.send(anyString(),anyString(),anyString())).thenReturn(OutboundSmsResult.failed(d.getSimNumber(),"fixture"));
        activation.initiateCheck(d);verify(devices,never()).save(any());verify(devices,never()).recordActivationPending(any(),any(),any(),any(),anyBoolean(),anyBoolean());
        var order=inOrder(pending,sms);order.verify(pending).set(anyString(),eq(d.getImei()),any(java.time.Duration.class));order.verify(sms).send(anyString(),anyString(),anyString());
    }
    @Test void healthySmsReplyChangesHealthWithoutInventingAnAuthoritativeGpsSample(){
        var d=device();d.setActivationStatus("PENDING");when(devices.findActivationDevice(d.getImei())).thenReturn(Optional.of(d));
        when(parser.parse("fixture reply",d.getManufacturer())).thenReturn(new DeviceStatusReply(6.5,3.3,0,false,90,12000,4,true,"fixture reply"));
        assertTrue(activation.handleActivationReply(d.getImei(),"08000000000","fixture reply"));assertEquals("ACTIVE",d.getActivationStatus());verify(devices).findActivationDevice(d.getImei());verify(devices).save(d);
        verify(redis).delete(DeviceActivationService.REDIS_PREFIX+"+2348000000000");
        // The service has no telemetry writer dependency: an un-timestamped SMS reply cannot become a live GPS report.
    }
    @Test void replyFromAnotherNumberThanTheCurrentSimIsIgnoredAndItsStaleCorrelationRemoved(){
        var d=device();d.setActivationStatus("PENDING");when(devices.findActivationDevice(d.getImei())).thenReturn(Optional.of(d));
        assertFalse(activation.handleActivationReply(d.getImei(),"+2348000000077","fixture reply"));
        assertEquals("PENDING",d.getActivationStatus());verify(devices,never()).save(any());verifyNoInteractions(parser,socket);
        verify(redis).delete(DeviceActivationService.REDIS_PREFIX+"+2348000000077");
    }
    @Test void replyWhenActivationIsNotPendingIsIgnored(){
        for(String status:List.of("ACTIVE","UNREACHABLE","MISCONFIGURED","UNACTIVATED")){
            var d=device();d.setActivationStatus(status);when(devices.findActivationDevice(d.getImei())).thenReturn(Optional.of(d));
            assertFalse(activation.handleActivationReply(d.getImei(),d.getSimNumber(),"fixture reply"));assertEquals(status,d.getActivationStatus());
        }
        verify(devices,never()).save(any());verifyNoInteractions(parser,socket);
    }
    @Test void missingSimOrUnknownDeviceIsIgnoredWithoutThrowing(){
        var d=device();d.setActivationStatus("PENDING");d.setSimNumber(null);when(devices.findActivationDevice(d.getImei())).thenReturn(Optional.of(d));
        assertFalse(activation.handleActivationReply(d.getImei(),"+2348000000000","fixture reply"));
        when(devices.findActivationDevice("unknown")).thenReturn(Optional.empty());assertFalse(activation.handleActivationReply("unknown","+2348000000000","fixture reply"));
        verify(devices,never()).save(any());
    }
    @Test void simChangeRetiresThePendingCorrelationForTheOldNumber(){
        var listener=new DeviceSimChangeListener();@SuppressWarnings("unchecked") org.springframework.beans.factory.ObjectProvider<DeviceActivationService> provider=mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(activation);org.springframework.test.util.ReflectionTestUtils.setField(listener,"activation",provider);
        var d=device();org.springframework.test.util.ReflectionTestUtils.invokeMethod(d,"rememberPersistedSimNumber");
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(listener,"afterUpdate",d);verify(redis,never()).delete(anyString());
        d.setSimNumber("+2348000000055");org.springframework.test.util.ReflectionTestUtils.invokeMethod(listener,"afterUpdate",d);
        verify(redis).delete(DeviceActivationService.REDIS_PREFIX+"+2348000000000");assertEquals("+2348000000055",d.getPersistedSimNumber());
    }
}
