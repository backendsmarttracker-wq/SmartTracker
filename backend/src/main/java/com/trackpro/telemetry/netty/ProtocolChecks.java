package com.trackpro.telemetry.netty;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.CorruptedFrameException;
import io.netty.util.AttributeKey;

public final class ProtocolChecks {
    private static final AttributeKey<Integer> BAD=AttributeKey.valueOf("telemetry.bad-frames");
    private ProtocolChecks(){}
    public static int x25(ByteBuf bytes,int start,int length){return crc(bytes,start,length,0xffff,0x8408)^0xffff;}
    public static int ibm(ByteBuf bytes,int start,int length){return crc(bytes,start,length,0,0xa001);}
    private static int crc(ByteBuf bytes,int start,int length,int value,int polynomial){
        for(int offset=start;offset<start+length;offset++){
            value^=bytes.getUnsignedByte(offset);
            for(int bit=0;bit<8;bit++)value=(value&1)!=0?(value>>>1)^polynomial:value>>>1;
        }
        return value&0xffff;
    }
    public static void bad(ChannelHandlerContext context){
        Integer previous=context.channel().attr(BAD).get();int count=previous==null?1:previous+1;context.channel().attr(BAD).set(count);
        if(count>=8){context.executor().execute(context::close);throw new CorruptedFrameException("Malformed telemetry frame limit exceeded");}
    }
    public static boolean blocked(ChannelHandlerContext context){Integer count=context.channel().attr(BAD).get();return count!=null&&count>=8;}
    public static void oversized(ChannelHandlerContext context,ByteBuf input){
        input.skipBytes(input.readableBytes());context.channel().attr(BAD).set(8);context.executor().execute(context::close);
        throw new io.netty.handler.codec.TooLongFrameException("Telemetry frame exceeds limit");
    }
}
