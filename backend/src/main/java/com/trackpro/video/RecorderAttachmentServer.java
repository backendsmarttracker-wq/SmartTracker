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

@Component @ConditionalOnProperty(name="trackpro.video.recorder.enabled",havingValue="true")
public class RecorderAttachmentServer implements InitializingBean,DisposableBean {
    private final RecorderProperties properties;private final RecorderAttachmentAdmission admissions;private final MettaFiles files;private final MettaReportService reports;
    private final ChannelGroup channels=new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);private final Map<String,AtomicInteger> perAddress=new ConcurrentHashMap<>();private final AtomicInteger count=new AtomicInteger();
    private EventLoopGroup boss,network;private DefaultEventExecutorGroup work;private Channel listener;
    public RecorderAttachmentServer(RecorderProperties properties,RecorderAttachmentAdmission admissions,MettaFiles files,MettaReportService reports){this.properties=properties;this.admissions=admissions;this.files=files;this.reports=reports;}
    @Override public void afterPropertiesSet()throws Exception{
        boss=new NioEventLoopGroup(1);network=new NioEventLoopGroup(2);work=new DefaultEventExecutorGroup(4,new DefaultThreadFactory("recorder-attachments"),256,RejectedExecutionHandlers.reject());
        try{listener=new ServerBootstrap().group(boss,network).channel(NioServerSocketChannel.class).childOption(ChannelOption.TCP_NODELAY,true).childHandler(new ChannelInitializer<SocketChannel>(){protected void initChannel(SocketChannel channel){channel.pipeline().addLast(new IdleStateHandler(120,0,0)).addLast(new MettaWireDecoder()).addLast(work,new Handler());}}).bind(properties.attachmentPort()).sync().channel();}
        catch(Exception failure){destroy();throw failure;}
    }
    private final class Handler extends SimpleChannelInboundHandler<byte[]> {
        private final MettaAssembly assembly=new MettaAssembly();private RecorderAttachmentAdmission.Grant grant;private RecorderAttachmentAdmission.File file;private MettaFiles.Upload upload;
        private String terminal,address;private int version,sequence;private boolean counted;private long checked;private java.util.concurrent.ScheduledFuture<?> handshake;
        @Override public void channelActive(ChannelHandlerContext context){address=((java.net.InetSocketAddress)context.channel().remoteAddress()).getAddress().getHostAddress();int total=count.incrementAndGet(),same=perAddress.computeIfAbsent(address,ignored->new AtomicInteger()).incrementAndGet();counted=true;channels.add(context.channel());if(total>64||same>8)context.close();handshake=context.executor().schedule(()->{if(grant==null)context.close();},15,TimeUnit.SECONDS);}
        private void validate(boolean force){if(grant==null||file==null)throw new IllegalArgumentException("Attachment file has not been admitted");long now=System.nanoTime();if(force||now-checked>TimeUnit.SECONDS.toNanos(2)){admissions.renew(grant,file);checked=now;}}
        @Override protected void channelRead0(ChannelHandlerContext context,byte[] wire)throws Exception{
            if(wire[0]!=0x7e){
                validate(false);var r=new Reader(wire);if(r.u32()!=0x30316364L)throw new IllegalArgumentException("Invalid attachment chunk prefix");String name=r.text(50).replace("\0","");long offset=r.u32(),length=r.u32();if(!name.equals(file.name())||length<1||length>65536||offset+length>file.size()||r.remaining()!=length)throw new IllegalArgumentException("Attachment range exceeds admission");byte[] bytes=r.bytes((int)length);if(!file.received())files.chunk(upload,name,offset,bytes);return;
            }
            var fragment=decode(wire);String number=fragment.terminal().replaceFirst("^0+(?!$)","");
            if(terminal!=null&&(!terminal.equals(number)||version!=fragment.version())||fragment.total()>16)throw new IllegalArgumentException("Attachment transport identity changed");
            var message=assembly.accept(fragment);if(message==null){ack(context,fragment);return;}
            if(message.id()==0x1210){
                if(file!=null&&!file.received())throw new IllegalArgumentException("Attachment file is still incomplete");
                var report=MettaReports.decode(message.id(),message.body());grant=admissions.authorize(number,report.data());terminal=number;version=fragment.version();file=null;upload=null;if(handshake!=null)handshake.cancel(false);ack(context,message);return;
            }
            if(grant==null)throw new IllegalArgumentException("Attachment request authentication required");
            var report=MettaReports.decode(message.id(),message.body()).data();String name=String.valueOf(report.get("name"));
            if(message.id()==0x1211){
                if(file!=null&&!file.received())throw new IllegalArgumentException("Previous attachment is incomplete");
                file=admissions.begin(grant,name,((Number)report.get("size")).longValue(),((Number)report.get("fileType")).intValue());
                if(!file.received())upload=files.beginBound(grant.identity().device(),name,file.type(),file.size(),file.id(),grant.identity().organisation(),grant.identity().boundary());else upload=null;checked=0;ack(context,message);return;
            }
            if(message.id()!=0x1212||file==null||!file.name().equals(name)||file.type()!=((Number)report.get("fileType")).intValue()||file.size()!=((Number)report.get("size")).longValue())throw new IllegalArgumentException("Attachment completion does not match its admission");
            validate(true);byte[] response;
            if(file.received())response=new Writer().string8(name).u8(file.type()).u8(0).u8(0).array();
            else{
                response=files.completion(upload,name,file.type(),file.size());
                if(files.completed(upload)){
                    admissions.received(grant,file);reports.saveEvent(grant.identity().device(),"ATTACHMENT_READY",Map.of("fileId",file.id(),"name",name,"size",file.size()),message.id(),message.sequence(),"jt808");
                    file=new RecorderAttachmentAdmission.File(file.id(),file.request(),file.name(),file.size(),file.type(),null,true);upload=null;
                }
            }
            reply(context,message,0x9212,response);
        }
        private void ack(ChannelHandlerContext context,Message message){reply(context,message,0x8001,new Writer().u16(message.sequence()).u16(message.id()).u8(0).array());}
        private void reply(ChannelHandlerContext context,Message message,int id,byte[] body){context.writeAndFlush(Unpooled.wrappedBuffer(encode(new Message(id,message.terminal(),sequence++&32767,message.version(),1,1,body))));}
        @Override public void channelInactive(ChannelHandlerContext context){if(handshake!=null)handshake.cancel(false);if(upload!=null)files.abandon(upload);if(file!=null)try{admissions.release(file);}catch(RuntimeException ignored){}if(counted){count.decrementAndGet();perAddress.computeIfPresent(address,(ignored,value)->value.decrementAndGet()==0?null:value);counted=false;}}
        @Override public void userEventTriggered(ChannelHandlerContext context,Object event){if(event instanceof IdleStateEvent)context.close();}
        @Override public void exceptionCaught(ChannelHandlerContext context,Throwable failure){context.close();}
    }
    @Override public void destroy(){if(listener!=null)listener.close();channels.close();if(work!=null)work.shutdownGracefully();if(network!=null)network.shutdownGracefully();if(boss!=null)boss.shutdownGracefully();}
}
