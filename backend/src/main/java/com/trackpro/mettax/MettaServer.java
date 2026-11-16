package com.trackpro.mettax;

import static com.trackpro.mettax.MettaCodec.*;

import io.netty.bootstrap.*;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.*;
import io.netty.channel.socket.nio.*;
import io.netty.handler.timeout.*;
import io.netty.util.concurrent.DefaultEventExecutorGroup;
import java.util.*;
import org.slf4j.*;
import org.springframework.beans.factory.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * MettaX control adapter in front of Traccar: keeps gateway authentication/media and adds vendor
 * reports.
 */
@Component
@ConditionalOnProperty(name = "trackpro.mettax.enabled", havingValue = "true")
public class MettaServer implements InitializingBean, DisposableBean {
  private static final Logger log = LoggerFactory.getLogger(MettaServer.class);
  private final MettaConnections connections;
  private final MettaReportService reports;
  private final MettaFiles files;
  private final int controlPort, attachmentPort, gatewayPort;
  private final String gatewayHost;
  private EventLoopGroup boss, workers;
  private DefaultEventExecutorGroup processing;
  private final List<Channel> listeners = new ArrayList<>();

  public MettaServer(
      MettaConnections connections,
      MettaReportService reports,
      MettaFiles files,
      @Value("${trackpro.mettax.control-port:5016}") int controlPort,
      @Value("${trackpro.mettax.attachment-port:5017}") int attachmentPort,
      @Value("${trackpro.mettax.gateway-host:traccar}") String gatewayHost,
      @Value("${trackpro.mettax.gateway-port:5015}") int gatewayPort) {
    this.connections = connections;
    this.reports = reports;
    this.files = files;
    this.controlPort = controlPort;
    this.attachmentPort = attachmentPort;
    this.gatewayHost = gatewayHost;
    this.gatewayPort = gatewayPort;
  }

  @Override
  public void afterPropertiesSet() throws InterruptedException {
    boss = new NioEventLoopGroup(1);
    workers = new NioEventLoopGroup(2);
    processing = new DefaultEventExecutorGroup(4);
    try {
      bind(controlPort, false);
      bind(attachmentPort, true);
    } catch (Exception e) {
      destroy();
      throw e;
    }
  }

  private void bind(int port, boolean attachments) throws InterruptedException {
    if (port < 1 || port > 65535)
      throw new IllegalArgumentException("Invalid MettaX listener port");
    Channel server =
        new ServerBootstrap()
            .group(boss, workers)
            .channel(NioServerSocketChannel.class)
            .childOption(ChannelOption.AUTO_READ, attachments)
            .childOption(ChannelOption.TCP_NODELAY, true)
            .childOption(ChannelOption.SO_KEEPALIVE, true)
            .childHandler(
                new ChannelInitializer<SocketChannel>() {
                  protected void initChannel(SocketChannel ch) {
                    ch.pipeline()
                        .addLast(new IdleStateHandler(300, 0, 0))
                        .addLast(new MettaWireDecoder())
                        .addLast(processing, new Handler(attachments));
                  }
                })
            .bind(port)
            .sync()
            .channel();
    listeners.add(server);
    log.info("MettaX {} listener on {}", attachments ? "attachments" : "control", port);
  }

  @Override
  public void destroy() {
    listeners.forEach(Channel::close);
    if (processing != null) processing.shutdownGracefully();
    if (workers != null) workers.shutdownGracefully();
    if (boss != null) boss.shutdownGracefully();
  }

  private final class Handler extends SimpleChannelInboundHandler<byte[]> {
    private final boolean attachment;
    private Channel gateway;
    private volatile UUID device;
    private volatile Message identity;
    private volatile MettaConnections.Session session;
    private final MettaAssembly assembly = new MettaAssembly();
    private final Map<String, MettaFiles.Upload> uploads = new HashMap<>();
    private Set<String> expectedFiles = Set.of();
    private volatile int authSequence = -1;
    private int responseSequence = 0;

    Handler(boolean attachment) {
      this.attachment = attachment;
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) {
      if (!attachment) {
        ctx.channel().config().setAutoRead(false);
        new Bootstrap()
            .group(ctx.channel().eventLoop())
            .channel(NioSocketChannel.class)
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 5000)
            .handler(
                new ChannelInitializer<SocketChannel>() {
                  protected void initChannel(SocketChannel ch) {
                    ch.pipeline()
                        .addLast(new MettaWireDecoder())
                        .addLast(
                            processing,
                            new SimpleChannelInboundHandler<byte[]>() {
                              protected void channelRead0(
                                  ChannelHandlerContext upstream, byte[] bytes) {
                                try {
                                  Message m = decode(bytes);
                                  if (m.id() == 0x8001 && authSequence >= 0) {
                                    Reader r = new Reader(m.body());
                                    int seq = r.u16(), id = r.u16(), result = r.u8();
                                    if (seq == authSequence
                                        && id == 0x0102
                                        && result == 0
                                        && device != null) {
                                      session =
                                          new MettaConnections.Session(
                                              device,
                                              identity.terminal(),
                                              identity.version(),
                                              ctx.channel());
                                      connections.authenticated(session);
                                    }
                                  }
                                  ctx.writeAndFlush(Unpooled.wrappedBuffer(bytes));
                                } catch (Exception e) {
                                  ctx.close();
                                }
                              }

                              @Override
                              public void channelInactive(ChannelHandlerContext upstream) {
                                ctx.close();
                              }

                              @Override
                              public void exceptionCaught(
                                  ChannelHandlerContext upstream, Throwable error) {
                                upstream.close();
                                ctx.close();
                              }
                            });
                  }
                })
            .connect(gatewayHost, gatewayPort)
            .addListener(
                (ChannelFutureListener)
                    future -> {
                      if (future.isSuccess()) {
                        gateway = future.channel();
                        ctx.channel().config().setAutoRead(true);
                      } else ctx.close();
                    });
      }
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, byte[] wire) throws Exception {
      if (wire[0] != 0x7e) {
        if (!attachment || device == null)
          throw new IllegalArgumentException("Unauthenticated attachment");
        Reader r = new Reader(wire);
        r.u32();
        String name = r.text(50).replace("\0", "");
        long offset = r.u32();
        int length = (int) r.u32();
        files.chunk(uploads.get(name), name, offset, r.bytes(length));
        return;
      }
      Message fragment = decode(wire);
      if (identity != null && !identity.terminal().equals(fragment.terminal()))
        throw new IllegalArgumentException("Terminal identity changed mid-session");
      if (!attachment && identity == null) {
        if (fragment.id() != 0x0100 && fragment.id() != 0x0102)
          throw new IllegalArgumentException("Camera must register/authenticate first");
        device = reports.resolve(fragment.terminal());
        identity = fragment;
      }
      boolean local =
          attachment
              || Set.of(0x0200, 0x0704, 0x0805, 0x0900, 0x1205, 0x1206, 0x0e10)
                  .contains(fragment.id())
              || fragment.id() == 0x1001;
      // Standard responses must also reach the gateway so its own command handling remains intact.
      if (!attachment && fragment.id() == 0x0001 && session != null) {
        Message complete = assembly.accept(fragment);
        if (complete != null) reports.accept(device, complete);
        forward(wire);
        return;
      }
      if (!local) {
        if (fragment.id() == 0x0102) authSequence = fragment.sequence();
        forward(wire);
        return;
      }
      if (!attachment && session == null)
        throw new IllegalArgumentException("Camera is not authenticated");
      Message message = assembly.accept(fragment);
      if (message == null) {
        if (fragment.id() == 0x0e10) {
          if (fragment.part() == fragment.total()) {
            var missing = assembly.missing(fragment);
            Writer request = new Writer().u16(fragment.sequence()).u16(missing.size());
            missing.forEach(request::u16);
            reply(ctx, fragment, 0x8e10, request.array());
          }
        } else ack(ctx, fragment, 0);
        return;
      }
      if (attachment) {
        handleAttachment(ctx, message);
        return;
      }
      reports.accept(device, message);
      if (message.id() == 0x0e10)
        reply(ctx, message, 0x8e10, new Writer().u16(message.sequence()).u16(0).array());
      else if (message.id() != 0x1001) ack(ctx, fragment, 0);
    }

    private void handleAttachment(ChannelHandlerContext ctx, Message m) throws Exception {
      if (m.id() == 0x1210) {
        var report = MettaReports.decode(m.id(), m.body());
        device = files.attachmentDevice(report.data());
        if (!reports.resolve(m.terminal()).equals(device))
          throw new IllegalArgumentException(
              "Attachment terminal does not match the requested camera");
        identity = m;
        Set<String> names = new HashSet<>();
        for (Object value : (List<?>) report.data().get("files")) {
          @SuppressWarnings("unchecked")
          var file = (Map<String, Object>) value;
          if (((Number) file.get("size")).longValue() > 100L * 1024 * 1024 || names.size() >= 32)
            throw new IllegalArgumentException("Attachment limit exceeded");
          names.add(String.valueOf(file.get("name")));
        }
        expectedFiles = names;
        reports.accept(device, m);
        ack(ctx, m, 0);
      } else if (device != null && m.id() == 0x1211) {
        var data = MettaReports.decode(m.id(), m.body()).data();
        String name = String.valueOf(data.get("name"));
        if (!expectedFiles.contains(name) || uploads.containsKey(name))
          throw new IllegalArgumentException("File was not announced");
        uploads.put(
            name,
            files.begin(
                device,
                name,
                ((Number) data.get("fileType")).intValue(),
                ((Number) data.get("size")).longValue()));
        ack(ctx, m, 0);
      } else if (device != null && m.id() == 0x1212) {
        var data = MettaReports.decode(m.id(), m.body()).data();
        String name = String.valueOf(data.get("name"));
        var upload = uploads.get(name);
        byte[] result =
            files.completion(
                upload,
                name,
                ((Number) data.get("fileType")).intValue(),
                ((Number) data.get("size")).longValue());
        reply(ctx, m, 0x9212, result);
        if (files.completed(upload)) {
          reports.saveEvent(
              device,
              "ATTACHMENT_READY",
              Map.of("fileId", upload.id, "name", name, "size", upload.size),
              m.id(),
              m.sequence());
          uploads.remove(name);
        }
      } else throw new IllegalArgumentException("Unexpected attachment control message");
    }

    private void forward(byte[] wire) {
      if (gateway == null || !gateway.isActive() || !gateway.isWritable())
        throw new IllegalStateException("Gateway is not ready");
      gateway.writeAndFlush(Unpooled.wrappedBuffer(wire));
    }

    private void ack(ChannelHandlerContext ctx, Message m, int result) {
      reply(ctx, m, 0x8001, new Writer().u16(m.sequence()).u16(m.id()).u8(result).array());
    }

    private void reply(ChannelHandlerContext ctx, Message m, int id, byte[] body) {
      int sequence = responseSequence++ & 32767;
      int total = Math.max(1, (body.length + 1022) / 1023);
      for (int part = 1; part <= total; part++)
        ctx.writeAndFlush(
            Unpooled.wrappedBuffer(
                encode(
                    new Message(
                        id,
                        m.terminal(),
                        sequence,
                        m.version(),
                        total,
                        part,
                        Arrays.copyOfRange(
                            body, (part - 1) * 1023, Math.min(part * 1023, body.length))))));
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
      if (session != null) connections.disconnected(session);
      uploads.values().forEach(files::abandon);
      if (gateway != null) gateway.close();
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object event) {
      if (event instanceof IdleStateEvent) ctx.close();
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable e) {
      log.warn("MettaX connection rejected: {}", e.getMessage());
      ctx.close();
    }
  }
}
