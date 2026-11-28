package com.trackpro.video;

import com.trackpro.mettax.*;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.channel.*;
import io.netty.channel.group.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.timeout.*;
import io.netty.util.concurrent.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component @ConditionalOnProperty(name="trackpro.video.live.enabled",havingValue="true")
public class VideoLiveIngress implements org.springframework.beans.factory.InitializingBean,org.springframework.beans.factory.DisposableBean {
    private final VideoLiveProperties properties;private final MettaConnections controls;private final RecorderControlServer nativeControls;private final VideoLiveManager manager;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private org.springframework.beans.factory.ObjectProvider<VideoCabinService> cabin;
    private final ChannelGroup channels=new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);private final AtomicInteger count=new AtomicInteger();private final Map<String,AtomicInteger> peers=new ConcurrentHashMap<>();
    private EventLoopGroup accept,network;private DefaultEventExecutorGroup work;private Channel listener;
    public VideoLiveIngress(VideoLiveProperties properties,MettaConnections controls,RecorderControlServer nativeControls,VideoLiveManager manager){this.properties=properties;this.controls=controls;this.nativeControls=nativeControls;this.manager=manager;}
    @Override public void afterPropertiesSet()throws Exception{
        accept=new NioEventLoopGroup(1);network=new NioEventLoopGroup(2);work=new DefaultEventExecutorGroup(4,new DefaultThreadFactory("recorder-video"),128,RejectedExecutionHandlers.reject());
        try{listener=new ServerBootstrap().group(accept,network).channel(NioServerSocketChannel.class).childOption(ChannelOption.TCP_NODELAY,true).childHandler(new ChannelInitializer<SocketChannel>(){protected void initChannel(SocketChannel channel){channel.pipeline().addLast(new IdleStateHandler(20,0,0)).addLast(new Decoder()).addLast(work,new Handler());}}).bind(properties.ingressPort()).sync().channel();}catch(Exception failed){destroy();throw failed;}
    }
    static final class Decoder extends ByteToMessageDecoder {
        @Override protected void decode(ChannelHandlerContext context,ByteBuf input,List<Object> output){
            while(input.readableBytes()>=16){int amount=Math.min(30,input.readableBytes());byte[] header=new byte[amount];input.getBytes(input.readerIndex(),header);int length=MettaMedia.length(header);if(length<0||input.readableBytes()<length)return;byte[] wire=new byte[length];input.readBytes(wire);output.add(MettaMedia.decode(wire));}
        }
    }
    private final class Handler extends SimpleChannelInboundHandler<MettaMedia.Packet> {
        private String address,terminal;private boolean counted,seen;private UUID device;private Channel controlChannel;private java.util.concurrent.ScheduledFuture<?> handshake;
        @Override public void channelActive(ChannelHandlerContext context){
            address=((java.net.InetSocketAddress)context.channel().remoteAddress()).getAddress().getHostAddress();counted=true;channels.add(context.channel());
            int total=count.incrementAndGet(),same=peers.computeIfAbsent(address,ignored->new AtomicInteger()).incrementAndGet();
            if(total>32||same>8){context.close();return;}
            handshake=context.executor().schedule(()->{if(!seen)context.close();},10,TimeUnit.SECONDS);
        }
        @Override protected void channelRead0(ChannelHandlerContext context,MettaMedia.Packet packet){
            try{
                if(packet.channel()<1||packet.channel()>32)throw new IllegalArgumentException("Invalid media channel");
                if(device==null){device=controls.resolve(packet.terminal());terminal=packet.terminal();}else if(!terminal.equals(packet.terminal()))throw new IllegalArgumentException("Media identity changed");
                var control=controls.current(device);if(control==null||!nativeControls.connected(device)||!(control.channel().remoteAddress() instanceof java.net.InetSocketAddress controlPeer)||!controlPeer.getAddress().equals(((java.net.InetSocketAddress)context.channel().remoteAddress()).getAddress()))throw new IllegalArgumentException("Media peer is not authenticated");
                if(controlChannel!=null&&controlChannel!=control.channel())throw new IllegalArgumentException("Media control session changed");controlChannel=control.channel();
                if(packet.dataType()==3){var audio=cabin==null?null:cabin.getIfAvailable();if(audio==null||!audio.receive(device,packet,context.channel()))throw new IllegalArgumentException("Audio has no private cabin admission");}else manager.receive(device,packet);seen=true;if(handshake!=null)handshake.cancel(false);
            }catch(RuntimeException invalid){context.close();}
        }
        @Override public void channelInactive(ChannelHandlerContext context){if(handshake!=null)handshake.cancel(false);if(counted){count.decrementAndGet();peers.computeIfPresent(address,(ignored,number)->number.decrementAndGet()<=0?null:number);counted=false;}}
        @Override public void userEventTriggered(ChannelHandlerContext context,Object event){if(event instanceof IdleStateEvent)context.close();}
        @Override public void exceptionCaught(ChannelHandlerContext context,Throwable failure){context.close();}
    }
    @Override public void destroy(){if(listener!=null)listener.close();channels.close();if(work!=null)work.shutdownGracefully();if(network!=null)network.shutdownGracefully();if(accept!=null)accept.shutdownGracefully();}
}
