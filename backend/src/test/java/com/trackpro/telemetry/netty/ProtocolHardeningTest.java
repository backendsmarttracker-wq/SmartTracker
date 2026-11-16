package com.trackpro.telemetry.netty;

import com.trackpro.mettax.*;
import com.trackpro.telemetry.DeviceFrame;
import io.netty.buffer.*;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProtocolHardeningTest {
    static final byte[] LOGIN=HexFormat.of().parseHex("78780d010357445101175699004f14660d0a");
    void release(Object value){io.netty.util.ReferenceCountUtil.release(value);}
    @Test void independentCheckVectorsMatchBothCrcAlgorithms(){
        ByteBuf bytes=Unpooled.copiedBuffer("123456789",StandardCharsets.US_ASCII);
        try{assertEquals(0x906e,ProtocolChecks.x25(bytes,0,9));assertEquals(0xbb3d,ProtocolChecks.ibm(bytes,0,9));}finally{bytes.release();}
    }
    @Test void everyGt06FragmentBoundaryPreservesTheCapturedFrame(){
        for(int cut=1;cut<LOGIN.length;cut++){
            var channel=new EmbeddedChannel(new TcpTelemetryDecoder());
            try{
                channel.writeInbound(Unpooled.wrappedBuffer(Arrays.copyOfRange(LOGIN,0,cut)));assertNull(channel.readOutbound());
                channel.writeInbound(Unpooled.wrappedBuffer(Arrays.copyOfRange(LOGIN,cut,LOGIN.length)));
                Object ack=channel.readOutbound();assertNotNull(ack);release(ack);
            }finally{channel.finishAndReleaseAll();}
        }
    }
    @Test void invalidGt06ChecksumCannotSetIdentityOrAcknowledge(){
        for(int offset=2;offset<LOGIN.length-2;offset++){
            byte[] bytes=LOGIN.clone();bytes[offset]^=1;
            var channel=new EmbeddedChannel(new TcpTelemetryDecoder());
            try{channel.writeInbound(Unpooled.wrappedBuffer(bytes));assertNull(channel.attr(TcpTelemetryDecoder.IMEI_KEY).get());assertNull(channel.readOutbound());assertNull(channel.readInbound());}
            finally{try{channel.finishAndReleaseAll();}catch(DecoderException rejected){}}
        }
    }
    void teltonikaLogin(EmbeddedChannel channel){
        byte[] login=new byte[17];login[1]=15;System.arraycopy("356307042441013".getBytes(StandardCharsets.US_ASCII),0,login,2,15);
        for(int i=0;i<17;i++)channel.writeInbound(Unpooled.wrappedBuffer(new byte[]{login[i]}));
        Object ack=channel.readOutbound();assertNotNull(ack);release(ack);
    }
    ByteBuf avl(int codec,boolean invalidCount){
        ByteBuf data=Unpooled.buffer();data.writeByte(codec).writeByte(1).writeLong(1785400000000L).writeByte(0);
        data.writeInt(33792000).writeInt(65244000).writeShort(42).writeShort(180).writeByte(11).writeShort(64);
        if(codec==8)data.writeZero(6);else data.writeZero(14);
        data.writeByte(invalidCount?2:1);
        ByteBuf wire=Unpooled.buffer();wire.writeInt(0).writeInt(data.readableBytes()).writeBytes(data,0,data.readableBytes()).writeInt(ProtocolChecks.ibm(data,0,data.readableBytes()));data.release();return wire;
    }
    @Test void bothTeltonikaCodecsRequireValidCrcCountsAndBoundedRecords(){
        for(int codec:new int[]{8,0x8e}){
            var channel=new EmbeddedChannel(new TcpTelemetryDecoder());
            try{
                teltonikaLogin(channel);
                ByteBuf corrupt=avl(codec,false);corrupt.setByte(corrupt.writerIndex()-1,corrupt.getByte(corrupt.writerIndex()-1)^1);channel.writeInbound(corrupt);
                assertNull(channel.readInbound());assertNull(channel.readOutbound());
                channel.writeInbound(avl(codec,true));assertNull(channel.readInbound());assertNull(channel.readOutbound());
                channel.writeInbound(avl(codec,false));assertInstanceOf(TelemetryPacket.class,channel.readInbound());assertNull(channel.readOutbound());
            }finally{channel.finishAndReleaseAll();}
        }
    }
    @Test void malformedFloodAndOversizedInputAreBounded(){
        var channel=new EmbeddedChannel(new TcpTelemetryDecoder());
        byte[] invalid=LOGIN.clone();invalid[14]^=1;
        try{
            assertThrows(DecoderException.class,()->{for(int i=0;i<8;i++)channel.writeInbound(Unpooled.wrappedBuffer(invalid.clone()));});assertFalse(channel.isOpen());
        }finally{try{channel.finishAndReleaseAll();}catch(DecoderException rejected){}}
        var oversized=new EmbeddedChannel(new TcpTelemetryDecoder());
        try{assertThrows(DecoderException.class,()->oversized.writeInbound(Unpooled.buffer(65537).writeZero(65537)));}
        finally{try{oversized.finishAndReleaseAll();}catch(DecoderException rejected){}}
    }
    @Test void unauthenticatedDeadlineAndByteFloodCloseTheConnection(){
        var idle=new EmbeddedChannel(new TelemetryConnectionGuard());idle.advanceTimeBy(11,TimeUnit.SECONDS);idle.runScheduledPendingTasks();assertFalse(idle.isOpen());idle.finishAndReleaseAll();
        var flood=new EmbeddedChannel(new TelemetryConnectionGuard());ByteBuf input=Unpooled.buffer(262145).writeZero(262145);flood.writeInbound(input);assertFalse(flood.isOpen());assertEquals(0,input.refCnt());flood.finishAndReleaseAll();
    }
    @Test void seededRandomAndTruncatedInputCannotEscapeDecoderBounds(){
        assertTimeoutPreemptively(Duration.ofSeconds(30),()->{
            var random=new Random(91337);
            for(int iteration=0;iteration<500;iteration++){
                byte[] bytes=new byte[random.nextInt(2048)];random.nextBytes(bytes);
                for(var decoder:List.of(new TcpTelemetryDecoder(),new Gt06Decoder(),new MettaWireDecoder())){
                    var channel=new EmbeddedChannel(decoder);
                    try{channel.writeInbound(Unpooled.wrappedBuffer(bytes.clone()));}
                    catch(DecoderException|IllegalArgumentException rejected){}
                    finally{try{channel.finishAndReleaseAll();}catch(DecoderException|IllegalArgumentException rejected){}}
                }
                String ascii="+RESP:GTFRI,"+new String(bytes,StandardCharsets.US_ASCII)+"$";
                assertDoesNotThrow(()->TcpTelemetryDecoder.parseQueclink(ascii));
                try{MettaCodec.decode(bytes);}catch(IllegalArgumentException rejected){}
            }
        });
    }
}
