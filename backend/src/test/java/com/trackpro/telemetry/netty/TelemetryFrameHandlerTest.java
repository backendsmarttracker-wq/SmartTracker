package com.trackpro.telemetry.netty;
import com.trackpro.telemetry.*;
import io.netty.buffer.ByteBuf;
import io.netty.channel.embedded.EmbeddedChannel;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TelemetryFrameHandlerTest {
    final TelemetryService service=mock(TelemetryService.class);
    final DeviceFrame frame=DeviceFrame.builder().imei("990000000000001").eventTime(Instant.now()).build();
    @Test void acknowledgesTheWholePacketOnlyAfterTheServiceReturnsFromCommit(){
        var packet=new TelemetryPacket(List.of(frame,frame),new byte[]{0,0,0,2});
        var channel=new EmbeddedChannel(new TelemetryFrameHandler(service));
        when(service.ingestPacket(packet.frames())).thenAnswer(call->{assertNull(channel.readOutbound());return 2;});
        try{channel.writeInbound(packet);ByteBuf ack=channel.readOutbound();assertEquals(2,ack.readInt());ack.release();assertTrue(channel.isOpen());verify(service).ingestPacket(packet.frames());}
        finally{channel.finishAndReleaseAll();}
    }
    @Test void failedOrPartialPersistenceGetsNoAcknowledgementAndTheTrackerCanReconnect(){
        for(boolean failure:List.of(false,true)){
            var local=mock(TelemetryService.class);var packet=new TelemetryPacket(List.of(frame),new byte[]{0,0,0,1});
            if(failure)when(local.ingestPacket(packet.frames())).thenThrow(new IllegalStateException("fixture storage failure"));
            else when(local.ingestPacket(packet.frames())).thenReturn(0);
            var channel=new EmbeddedChannel(new TelemetryFrameHandler(local));
            try{channel.writeInbound(packet);assertNull(channel.readOutbound());assertFalse(channel.isOpen());}
            finally{channel.finishAndReleaseAll();}
        }
    }
    @Test void packetCopiesRecordsAndAcknowledgementAndRejectsOversizedInput(){
        byte[] ack={0,0,0,1};var packet=new TelemetryPacket(List.of(frame),ack);ack[3]=99;
        assertEquals(1,packet.acknowledgement()[3]);packet.acknowledgement()[3]=88;assertEquals(1,packet.acknowledgement()[3]);
        assertThrows(IllegalArgumentException.class,()->new TelemetryPacket(java.util.Collections.nCopies(101,frame),ack));
    }
}
