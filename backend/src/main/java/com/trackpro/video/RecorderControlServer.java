package com.trackpro.video;

import com.trackpro.mettax.*;
import static com.trackpro.mettax.MettaCodec.*;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.group.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.timeout.*;
import io.netty.util.concurrent.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Native recorder control has no upstream gateway dependency; all media sockets remain separately authorized. */
@Component @ConditionalOnProperty(name="trackpro.video.recorder.enabled",havingValue="true")
public class RecorderControlServer implements InitializingBean,DisposableBean {
    private final RecorderProperties properties;private final RecorderIdentityService identities;private final RecorderCommandService commands;private final MettaConnections connections;private final MettaReportService reports;
    private record Authenticated(RecorderIdentityService.Identity identity,Channel channel){}
    private final Map<UUID,Authenticated> authenticated=new ConcurrentHashMap<>();
    private final Map<String,AtomicInteger> byAddress=new ConcurrentHashMap<>();private final AtomicInteger admitted=new AtomicInteger();
    private final ChannelGroup channels=new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);
    private EventLoopGroup boss,network;private DefaultEventExecutorGroup work;private Channel listener;
    public RecorderControlServer(RecorderProperties properties,RecorderIdentityService identities,RecorderCommandService commands,MettaConnections connections,MettaReportService reports){this.properties=properties;this.identities=identities;this.commands=commands;this.connections=connections;this.reports=reports;}
    public boolean connected(UUID device){var nativeSession=authenticated.get(device);var current=connections.current(device);return nativeSession!=null&&current!=null&&nativeSession.channel()==current.channel();}
    @Override public void afterPropertiesSet()throws Exception{
        boss=new NioEventLoopGroup(1);network=new NioEventLoopGroup(2);work=new DefaultEventExecutorGroup(4,new DefaultThreadFactory("recorder-control"),256,RejectedExecutionHandlers.reject());
        try{listener=new ServerBootstrap().group(boss,network).channel(NioServerSocketChannel.class).childOption(ChannelOption.TCP_NODELAY,true).childOption(ChannelOption.SO_KEEPALIVE,true).childHandler(new ChannelInitializer<SocketChannel>(){protected void initChannel(SocketChannel channel){channel.pipeline().addLast(new IdleStateHandler(300,0,0)).addLast(new MettaWireDecoder()).addLast(work,new Handler());}}).bind(properties.controlPort()).sync().channel();}
        catch(Exception failure){destroy();throw failure;}
    }
    private final class Handler extends SimpleChannelInboundHandler<byte[]> {
        private final MettaAssembly assembly=new MettaAssembly(2,512*1024);private String terminal,address;private int version=-2,sequence,registrations;private RecorderIdentityService.Identity identity;private MettaConnections.Session session;private boolean counted;private java.util.concurrent.ScheduledFuture<?> handshake;
        @Override public void channelActive(ChannelHandlerContext context){
            address=((java.net.InetSocketAddress)context.channel().remoteAddress()).getAddress().getHostAddress();
            int total=admitted.incrementAndGet(),same=byAddress.computeIfAbsent(address,ignored->new AtomicInteger()).incrementAndGet();counted=true;channels.add(context.channel());
            if(total>128||same>32)context.close();
            handshake=context.executor().schedule(()->{if(identity==null)context.close();},15,TimeUnit.SECONDS);
        }
        @Override protected void channelRead0(ChannelHandlerContext context,byte[] wire){
            try{
                var fragment=decode(wire);String number=fragment.terminal().replaceFirst("^0+(?!$)","");
                if(terminal==null){terminal=number;version=fragment.version();}
                if(!terminal.equals(number)||version!=fragment.version()||fragment.total()>512)throw new IllegalArgumentException("Recorder frame identity or budget changed");
                var message=assembly.accept(fragment);if(message==null){ack(context,fragment,0);return;}
                if(identity==null){
                    if(message.id()==0x0100){
                        if(++registrations>3)throw new IllegalArgumentException("Registration retry limit exceeded");
                        if(message.body().length<(message.version()>=0?76:25))throw new IllegalArgumentException("Invalid registration body");
                        try{String code=identities.registrationCode(terminal);reply(context,message,0x8100,new Writer().u16(message.sequence()).u8(0).text(code).array());}
                        catch(RuntimeException denied){reply(context,message,0x8100,new Writer().u16(message.sequence()).u8(3).array()).addListener(ChannelFutureListener.CLOSE);}return;
                    }
                    if(message.id()!=0x0102)throw new IllegalArgumentException("Recorder authentication required");
                    identity=identities.authenticate(terminal,message.body(),message.version());
                    session=new MettaConnections.Session(identity.device(),message.terminal(),message.version(),context.channel());authenticated.put(identity.device(),new Authenticated(identity,context.channel()));connections.authenticated(session);if(handshake!=null)handshake.cancel(false);identities.touch(identity);ack(context,message,0);return;
                }
                identities.validate(identity);
                switch(message.id()){
                    case 0x0002->{if(message.body().length!=0)throw new IllegalArgumentException("Invalid heartbeat");identities.touch(identity);ack(context,message,0);}
                    case 0x0001->{commands.acknowledge(identity,message.body());reports.accept(identity.device(),message,"jt808",identity);}
                    case 0x1003->{commands.capabilities(identity,message.body());ack(context,message,0);}
                    case 0x0104->{commands.parameterReply(identity,message.body());ack(context,message,0);}
                    case 0x1205,0x1206->{commands.recordingReply(identity,message.id(),message.body());ack(context,message,0);}
                    case 0x0005->{if(!commands.resend(identity,message.body(),session))ack(context,message,1);}
                    case 0x0200,0x0704,0x0805,0x0900,0x0e10->{reports.accept(identity.device(),message,"jt808",identity);ack(context,message,0);}
                    case 0x0003->context.close();
                    default->ack(context,message,3);
                }
            }catch(RuntimeException invalid){context.close();}
        }
        private ChannelFuture ack(ChannelHandlerContext context,Message message,int result){return reply(context,message,0x8001,new Writer().u16(message.sequence()).u16(message.id()).u8(result).array());}
        private ChannelFuture reply(ChannelHandlerContext context,Message message,int id,byte[] body){return context.writeAndFlush(Unpooled.wrappedBuffer(encode(new Message(id,message.terminal(),sequence++&32767,message.version(),1,1,body))));}
        @Override public void channelInactive(ChannelHandlerContext context){
            if(handshake!=null)handshake.cancel(false);
            if(session!=null){connections.disconnected(session);authenticated.remove(identity.device(),new Authenticated(identity,context.channel()));}
            if(counted){admitted.decrementAndGet();byAddress.computeIfPresent(address,(ignored,count)->count.decrementAndGet()==0?null:count);counted=false;}
        }
        @Override public void userEventTriggered(ChannelHandlerContext context,Object event){if(event instanceof IdleStateEvent)context.close();}
        @Override public void exceptionCaught(ChannelHandlerContext context,Throwable failure){context.close();}
    }
    @Override public void destroy(){if(listener!=null)listener.close();channels.close();if(work!=null)work.shutdownGracefully();if(network!=null)network.shutdownGracefully();if(boss!=null)boss.shutdownGracefully();}
}
