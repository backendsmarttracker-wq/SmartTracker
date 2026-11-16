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
        callbacks.get("trackpro/ingress/+/gps").messageArrived("trackpro/ingress/123456789012345/gps",message("{\"lat\":6.5,\"lon\":3.4}"));
        var frame=ArgumentCaptor.forClass(DeviceFrame.class);verify(telemetry).ingestTelemetry(frame.capture());assertEquals("123456789012345",frame.getValue().imei());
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
}
