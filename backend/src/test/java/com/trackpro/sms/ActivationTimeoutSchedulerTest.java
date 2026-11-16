package com.trackpro.sms;

import com.trackpro.config.SmsProperties;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ActivationTimeoutSchedulerTest {
    final DeviceRepository devices=mock(DeviceRepository.class);final DeviceActivationService activation=mock(DeviceActivationService.class);
    final SimpMessagingTemplate socket=mock(SimpMessagingTemplate.class);final SmsProperties props=new SmsProperties();
    final ActivationTimeoutScheduler scheduler=new ActivationTimeoutScheduler(devices,activation,socket,props);
    DeviceEntity pending(int attempts){var d=new DeviceEntity();d.setId(UUID.randomUUID());d.setImei("990000000000001");d.setSimNumber("+2348000000000");d.setActivationStatus("PENDING");d.setActivationAttempts(attempts);d.setActivationAttemptedAt(Instant.now().minusSeconds(86400));return d;}
    void due(DeviceEntity... rows){when(devices.findByActivationStatusAndActivationAttemptedAtBefore(eq("PENDING"),any(),any())).thenReturn(List.of(rows));}

    @Test void onlyTheInstanceThatWinsTheConditionalClaimRedispatches(){
        var won=pending(0);var lost=pending(0);due(won,lost);
        when(devices.claimActivationRetry(eq(won.getId()),eq(0),any(),any())).thenReturn(1);
        when(devices.claimActivationRetry(eq(lost.getId()),eq(0),any(),any())).thenReturn(0);
        scheduler.checkForTimedOutActivations();
        verify(activation).initiateCheck(won);verify(activation,never()).initiateCheck(lost);verify(devices,never()).save(any());
    }
    @Test void exhaustedAttemptIsMarkedUnreachableOnlyByTheClaimingInstance(){
        int limit=props.getActivation().getRetryAttempts();var won=pending(limit);var lost=pending(limit);due(won,lost);
        when(devices.markActivationUnreachable(eq(won.getId()),eq(limit),any())).thenReturn(1);
        when(devices.markActivationUnreachable(eq(lost.getId()),eq(limit),any())).thenReturn(0);
        scheduler.checkForTimedOutActivations();
        verify(socket,times(1)).convertAndSend(eq("/topic/admin/device-activation"),any(Object.class));
        verify(activation).forgetPending(won.getSimNumber());verify(activation,never()).initiateCheck(any());verify(devices,never()).save(any());
    }
}
