package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.mettax.MettaCodec;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecorderProtocolTest {
    final ObjectMapper json=new ObjectMapper();
    @Test void encodesCapabilityAndParameterControlMessages()throws Exception{
        assertEquals(0x9003,RecorderProtocol.encode("capabilities",json.createObjectNode()).messageId());
        assertEquals(0,RecorderProtocol.encode("parametersRead",json.createObjectNode()).body().length);
        var encoded=RecorderProtocol.encode("parametersWrite",json.readTree("{\"parameters\":[{\"id\":85,\"valueHex\":\"00000050\"}]}"));
        var reader=new MettaCodec.Reader(encoded.body());assertEquals(0x8103,encoded.messageId());assertEquals(1,reader.u8());assertEquals(85,reader.u32());assertEquals(4,reader.u8());assertEquals(80,reader.u32());
        assertFalse(json.valueToTree(encoded.safeArguments()).toString().contains("00000050"));
        assertThrows(IllegalArgumentException.class,()->RecorderProtocol.encode("parametersWrite",json.readTree("{\"parameters\":[{\"id\":85,\"valueHex\":\"00\"},{\"id\":85,\"valueHex\":\"01\"}]}")));
    }
    @Test void validatesCapabilitiesAndKeepsReportedAndSupportedChannelCountsSeparate(){
        byte[] bytes={6,1,0,1,0,80,1,98,1,32};var report=RecorderProtocol.capabilities(bytes);assertEquals("h264",report.get("videoCodec"));assertEquals(32,report.get("supportedVideoChannels"));
        bytes[9]=64;report=RecorderProtocol.capabilities(bytes);assertEquals(64,report.get("reportedVideoChannels"));assertEquals(32,report.get("supportedVideoChannels"));
        bytes[9]=0;assertThrows(IllegalArgumentException.class,()->RecorderProtocol.capabilities(bytes));
        assertThrows(IllegalArgumentException.class,()->RecorderProtocol.capabilities(new byte[9]));
    }
    @Test void parameterRepliesNeverExposeParameterValues(){
        var bytes=new MettaCodec.Writer().u16(19).u8(1).u32(0x10).u8(8).text("password").array();var reply=RecorderProtocol.parameterReply(bytes);
        assertEquals(19,reply.get("responseSequence"));assertEquals("[masked]",reply.get("values"));assertFalse(json.valueToTree(reply).toString().contains("password"));
        assertThrows(IllegalArgumentException.class,()->RecorderProtocol.parameterReply(new byte[]{0,1,1}));
    }
    @Test void invalidChannelsAndMissingFieldsAreRejected()throws Exception{
        assertThrows(IllegalArgumentException.class,()->RecorderProtocol.encode("recordings",json.readTree("{\"channel\":33}")));
        assertThrows(IllegalArgumentException.class,()->RecorderProtocol.encode(null,json.createObjectNode()));
        assertThrows(IllegalArgumentException.class,()->RecorderProtocol.encode("terminalControl",json.createObjectNode()));
        assertEquals(0x8105,RecorderProtocol.encode("terminalControl",json.readTree("{\"control\":4}")).messageId());
        assertEquals(0x8203,RecorderProtocol.encode("confirmAlarm",json.readTree("{\"responseSequence\":8,\"alarmMask\":1}")).messageId());
    }
}
