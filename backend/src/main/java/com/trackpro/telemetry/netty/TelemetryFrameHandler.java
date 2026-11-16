package com.trackpro.telemetry.netty;

import com.trackpro.telemetry.DeviceFrame;
import com.trackpro.telemetry.TelemetryService;
import io.netty.channel.ChannelHandler.Sharable;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Receives decoded DeviceFrame objects from TcpTelemetryDecoder and hands them
 * to TelemetryService for persistence + broadcasting.
 */
@Sharable
public class TelemetryFrameHandler extends SimpleChannelInboundHandler<Object> {

    private static final Logger log = LoggerFactory.getLogger(TelemetryFrameHandler.class);

    private final TelemetryService telemetryService;

    public TelemetryFrameHandler(TelemetryService telemetryService) {
        super(false);
        this.telemetryService = telemetryService;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, Object message) {
        if(!(message instanceof DeviceFrame)&&!(message instanceof TelemetryPacket)){ctx.fireChannelRead(message);return;}
        var packet=message instanceof TelemetryPacket batch?batch:new TelemetryPacket(java.util.List.of((DeviceFrame)message),new byte[0]);
        try {
            int accepted=telemetryService.ingestPacket(packet.frames());
            if(accepted!=packet.frames().size())throw new IllegalStateException("Incomplete telemetry commit");
            if(packet.acknowledgement().length>0)ctx.writeAndFlush(io.netty.buffer.Unpooled.wrappedBuffer(packet.acknowledgement()));
        } catch (Exception e) {
            log.warn("Telemetry packet not acknowledged ({})",e.getClass().getSimpleName());
            ctx.close();
        }
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) {
        log.info("TCP device connected: {}", ctx.channel().remoteAddress());
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        String imei = ctx.channel().attr(TcpTelemetryDecoder.IMEI_KEY).get();
        if (imei == null) imei = ctx.channel().attr(Gt06Decoder.IMEI_KEY).get();
        log.info("TCP device disconnected: IMEI={} addr={}", imei, ctx.channel().remoteAddress());
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.warn("TCP channel error: {}", cause.getMessage());
        ctx.close();
    }
}
