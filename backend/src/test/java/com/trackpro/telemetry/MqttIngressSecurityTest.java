package com.trackpro.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.config.*;
import com.trackpro.service.DashcamService;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.eclipse.paho.client.mqttv3.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MqttIngressSecurityTest {
    final IMqttClient client=mock(IMqttClient.class);
    final TelemetryService telemetry=mock(TelemetryService.class);
    final DashcamService dashcam=mock(DashcamService.class);
    final TelemetryProperties props=new TelemetryProperties(null,new TelemetryProperties.Mqtt("","","","","trackpro/devices",true));
    Map<String,IMqttMessageListener> listeners()throws Exception {
        var listener=new MqttInboundListener(client,telemetry,props,new ObjectMapper(),dashcam);
        listener.subscribeOnStartup();
        var topics=ArgumentCaptor.forClass(String.class);var callbacks=ArgumentCaptor.forClass(IMqttMessageListener.class);
        verify(client,times(3)).subscribe(topics.capture(),eq(1),callbacks.capture());
        var result=new HashMap<String,IMqttMessageListener>();for(int i=0;i<3;i++)result.put(topics.getAllValues().get(i),callbacks.getAllValues().get(i));return result;
    }
    MqttMessage message(String json){return new MqttMessage(json.getBytes(StandardCharsets.UTF_8));}
    @Test void subscribesOnlyToIngressAndAcceptsAnObjectOnTheRightTopic()throws Exception {
        var callbacks=listeners();assertEquals(Set.of("trackpro/ingress/+/gps","trackpro/ingress/+/fuel","trackpro/ingress/+/dashcam"),callbacks.keySet());
        callbacks.get("trackpro/ingress/+/gps").messageArrived("trackpro/ingress/123456789012345/gps",message("{\"lat\":6.5,\"lon\":3.4,\"ts\":\"2026-11-16T08:00:00Z\"}"));
        var frame=ArgumentCaptor.forClass(DeviceFrame.class);verify(telemetry).ingestTelemetry(frame.capture());assertEquals("123456789012345",frame.getValue().imei());
        assertEquals(java.time.Instant.parse("2026-11-16T08:00:00Z"),frame.getValue().eventTime());
    }
    @Test void normalisedOutputAndMalformedTopicCannotLoopIntoIngress()throws Exception {
        var callback=listeners().get("trackpro/ingress/+/gps");
        for(String topic:List.of("trackpro/devices/123456789012345/gps","trackpro/ingress/+/gps","trackpro/ingress/123456789012345/fuel","trackpro/ingress/a/b/gps"))callback.messageArrived(topic,message("{}"));
        verifyNoInteractions(telemetry,dashcam);
    }
    @Test void oversizedDeepAndNonObjectMessagesHaveNoSideEffects()throws Exception {
        var callback=listeners().get("trackpro/ingress/+/gps");String topic="trackpro/ingress/123456789012345/gps";
        for(String input:List.of(" ".repeat(65537),"[1,2]","{broken","{\"a\":".repeat(40)+"0"+"}".repeat(40)))callback.messageArrived(topic,message(input));
        verifyNoInteractions(telemetry,dashcam);
    }
    static final String GPS="trackpro/ingress/123456789012345/gps",FUEL="trackpro/ingress/123456789012345/fuel";
    @Test void storageFailureIsRethrownSoThePublishIsNotAcknowledgedAndTheBrokerRedelivers()throws Exception {
        var callback=listeners().get("trackpro/ingress/+/gps");
        when(telemetry.ingestTelemetry(any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("fixture outage"));
        var payload=message("{\"lat\":6.5,\"lon\":3.4,\"ts\":1763280000000}");
        assertThrows(org.springframework.dao.DataAccessResourceFailureException.class,()->callback.messageArrived(GPS,payload));
        var stored=new com.trackpro.dto.telemetry.TelemetryEventDto(null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null);reset(telemetry);when(telemetry.ingestTelemetry(any())).thenReturn(stored);
        assertDoesNotThrow(()->callback.messageArrived(GPS,payload));
        var frame=ArgumentCaptor.forClass(DeviceFrame.class);verify(telemetry).ingestTelemetry(frame.capture());
        assertEquals(java.time.Instant.ofEpochMilli(1763280000000L),frame.getValue().eventTime());
    }
    @Test void transactionFailuresAreTransientButRejectedOrUnregisteredRecordsAreAcknowledged()throws Exception {
        var callback=listeners().get("trackpro/ingress/+/gps");var payload=message("{\"ign\":true}");
        when(telemetry.ingestTelemetry(any())).thenThrow(new org.springframework.transaction.CannotCreateTransactionException("fixture pool exhausted"));
        assertThrows(org.springframework.transaction.CannotCreateTransactionException.class,()->callback.messageArrived(GPS,payload));
        reset(telemetry);when(telemetry.ingestTelemetry(any())).thenThrow(new TelemetryRejectedException("CLOCK_AHEAD","fixture"));
        assertDoesNotThrow(()->callback.messageArrived(GPS,payload));
        reset(telemetry);when(telemetry.ingestTelemetry(any())).thenReturn(null);
        assertDoesNotThrow(()->callback.messageArrived(GPS,payload));
    }
    @Test void aPersistentlyFailingMessageIsReleasedAfterABoundedNumberOfDeliveries()throws Exception {
        var callback=listeners().get("trackpro/ingress/+/gps");var payload=message("{\"ign\":false}");
        when(telemetry.ingestTelemetry(any())).thenThrow(new IllegalStateException("fixture poison"));
        for(int attempt=1;attempt<MqttInboundListener.MAX_TRANSIENT_FAILURES;attempt++)assertThrows(IllegalStateException.class,()->callback.messageArrived(GPS,payload));
        assertDoesNotThrow(()->callback.messageArrived(GPS,payload));
        verify(telemetry,times(MqttInboundListener.MAX_TRANSIENT_FAILURES)).ingestTelemetry(any());
    }
    @Test void positionsNeedADeviceTimestampWhileStatusFramesAreStampedAtReceipt()throws Exception {
        var callback=listeners().get("trackpro/ingress/+/gps");
        callback.messageArrived(GPS,message("{\"lat\":6.5,\"lon\":3.4}"));
        callback.messageArrived(GPS,message("{\"lat\":6.5,\"lon\":3.4,\"ts\":\"yesterday\"}"));
        verifyNoInteractions(telemetry);
        callback.messageArrived(GPS,message("{\"ign\":false,\"power_cut\":false}"));
        var frame=ArgumentCaptor.forClass(DeviceFrame.class);verify(telemetry).ingestTelemetry(frame.capture());assertNull(frame.getValue().eventTime());
    }
    @Test void fuelUsesDeviceCaptureTimeAndRejectsSamplesWithoutIt()throws Exception {
        var callback=listeners().get("trackpro/ingress/+/fuel");
        callback.messageArrived(FUEL,message("{\"level_pct\":40}"));
        verifyNoInteractions(telemetry);
        callback.messageArrived(FUEL,message("{\"level_pct\":40,\"ts\":\"2026-11-16T08:00:00Z\",\"tank_id\":\"A\"}"));
        verify(telemetry).ingestFuelPacket(eq("123456789012345"),isNull(),isNull(),eq(40.0),isNull(),isNull(),isNull(),eq("A"),eq(java.time.Instant.parse("2026-11-16T08:00:00Z")));
        when(telemetry.ingestFuelPacket(any(),any(),any(),any(),any(),any(),any(),any(),any(java.time.Instant.class))).thenThrow(new org.springframework.dao.QueryTimeoutException("fixture"));
        assertThrows(org.springframework.dao.QueryTimeoutException.class,()->callback.messageArrived(FUEL,message("{\"level_pct\":41,\"ts\":\"2026-11-16T08:01:00Z\"}")));
    }
}
