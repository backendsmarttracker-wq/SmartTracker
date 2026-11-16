package com.trackpro.telemetry.netty;

import io.netty.buffer.ByteBuf;
import io.netty.channel.*;
import java.util.concurrent.*;

/** Per-connection byte budget and unauthenticated handshake deadline. */
public class TelemetryConnectionGuard extends ChannelInboundHandlerAdapter {
    private long window=System.nanoTime();
    private long bytes;
    private ScheduledFuture<?> loginDeadline;
    @Override public void channelActive(ChannelHandlerContext context)throws Exception {
        loginDeadline=context.executor().schedule(()->{
            if(context.channel().attr(TcpTelemetryDecoder.IMEI_KEY).get()==null&&context.channel().attr(Gt06Decoder.IMEI_KEY).get()==null)context.close();
        },10,TimeUnit.SECONDS);
        super.channelActive(context);
    }
    @Override public void channelInactive(ChannelHandlerContext context)throws Exception {
        if(loginDeadline!=null)loginDeadline.cancel(false);super.channelInactive(context);
    }
    @Override public void channelRead(ChannelHandlerContext context,Object message)throws Exception {
        long now=System.nanoTime();if(now-window>=TimeUnit.SECONDS.toNanos(1)){window=now;bytes=0;}
        if(message instanceof ByteBuf buffer){
            bytes+=buffer.readableBytes();
            if(bytes>262144){io.netty.util.ReferenceCountUtil.release(message);context.close();return;}
        }
        super.channelRead(context,message);
    }
}
