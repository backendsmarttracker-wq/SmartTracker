package com.trackpro.mettax;

import io.netty.bootstrap.*;
import io.netty.buffer.*;
import io.netty.channel.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.*;
import io.netty.channel.socket.nio.*;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.timeout.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Media relay preserves gateway HLS conversion and supplies the reverse audio path for intercom.
 */
@Component
@ConditionalOnProperty(name = "trackpro.mettax.enabled", havingValue = "true")
public class MettaMediaServer implements InitializingBean, DisposableBean {
  private record MediaSession(
      UUID device,
      String terminal,
      int logicalChannel,
      Channel channel,
      AtomicInteger sequence,
      AtomicLong samples,
      boolean audio) {}

  private final ConcurrentMap<String, MediaSession> sessions = new ConcurrentHashMap<>();
  private final MettaAudioBuffer audioBuffer;
  private final MettaConnections controls;
  private final int port, targetPort;
  private final String host;
  @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.video.RecorderMediaMetrics mediaMetrics;
  @org.springframework.beans.factory.annotation.Autowired(required=false) private org.springframework.beans.factory.ObjectProvider<com.trackpro.video.RecorderControlServer> nativeControls;
  private boolean nativeControl(UUID device){var server=nativeControls==null?null:nativeControls.getIfAvailable();return server!=null&&server.connected(device);}
  private EventLoopGroup group;
  private Channel listener;

  private record Lease(UUID device, int logicalChannel, int port, Channel listener, long created) {}

  private final ConcurrentMap<String, Lease> leases = new ConcurrentHashMap<>();

  @Value("${trackpro.mettax.voice-port-start:5270}")
  private int voiceStart = 5270;

  @Value("${trackpro.mettax.voice-port-end:5289}")
  private int voiceEnd = 5289;

  public synchronized int reserve(UUID device, int channel) {
    if(nativeControl(device))throw new IllegalArgumentException("Use managed recorder audio sessions");
    var control = controls.current(device);
    if (control == null) throw new IllegalStateException("Camera control session is not connected");
    if (control.terminal().length() > 12)
      throw new IllegalArgumentException(
          "Voice requires the 12-digit MettaX media identifier documented by the vendor");
    release(device, channel);
    sessions.remove(key(device,channel));
    if (voiceStart < 1 || voiceEnd > 65535 || voiceEnd < voiceStart || voiceEnd - voiceStart > 99)
      throw new IllegalStateException("Invalid voice port range");
    for (int p = voiceStart; p <= voiceEnd; p++) {
      final int port = p;
      if (leases.values().stream().anyMatch(l -> l.port() == port)) continue;
      try {
        Channel bound = bootstrap(device, channel).bind(port).sync().channel();
        leases.put(
            key(device, channel),
            new Lease(device, channel, port, bound, System.currentTimeMillis()));
        return port;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("Voice session was interrupted");
      } catch (Exception ignored) {
        /* Another listener may already own this port. */
      }
    }
    throw new IllegalStateException("All camera voice sessions are in use; retry shortly");
  }

  public synchronized void release(UUID device, int channel) {
    Lease l = leases.remove(key(device, channel));
    if (l != null) {
      l.listener().close();
      MediaSession s = sessions.remove(key(device, channel));
      if (s != null) s.channel().close();
    }
  }

  @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 30000)
  public void expireLeases() {
    for (var l : leases.values())
      if (!controls.online(l.device())
          || System.currentTimeMillis() - l.created() > 300000
              && !sessions.containsKey(key(l.device(), l.logicalChannel())))
        release(l.device(), l.logicalChannel());
  }

  public MettaMediaServer(
      MettaConnections controls,
      MettaAudioBuffer audioBuffer,
      @Value("${trackpro.mettax.media-port:5018}") int port,
      @Value("${trackpro.mettax.gateway-host:traccar}") String host,
      @Value("${trackpro.mettax.gateway-media-port:5263}") int targetPort) {
    this.controls = controls;
    this.audioBuffer = audioBuffer;
    this.port = port;
    this.host = host;
    this.targetPort = targetPort;
  }

  private static String key(UUID device, int channel) {
    return device + ":" + channel;
  }

  public void audio(UUID device, int channel, byte[] pcm) {
    MediaSession s = sessions.get(key(device, channel));
    if (!leases.containsKey(key(device,channel)) || s == null || !s.channel().isActive() || !controls.online(device))
      throw new IllegalStateException(
          "Start an intercom/broadcast session before sending microphone audio");
    if (!s.channel().isWritable()) throw new IllegalStateException("Camera audio link is busy");
    if (pcm.length == 0 || pcm.length > 16000 || (pcm.length & 1) != 0)
      throw new IllegalArgumentException(
          "Audio must be PCM16 little-endian, mono, 8000 Hz, up to 1 second");
    for (int offset = 0; offset < pcm.length; offset += 640) {
      byte[] part = Arrays.copyOfRange(pcm, offset, Math.min(pcm.length, offset + 640));
      s.channel()
          .writeAndFlush(
              Unpooled.wrappedBuffer(
                  MettaMedia.audio(
                      s.terminal(),
                      channel,
                      s.sequence().getAndIncrement(),
                      s.samples().getAndAdd(part.length / 2) / 8,
                      part)));
    }
  }

  @Override
  public void afterPropertiesSet() throws InterruptedException {
    group = new NioEventLoopGroup(2);
    try {
      listener = bootstrap(null, 0).bind(port).sync().channel();
    } catch (RuntimeException | InterruptedException error) {
      destroy();
      throw error;
    }
  }

  private ServerBootstrap bootstrap(UUID expectedDevice, int expectedChannel) {
    return new ServerBootstrap()
        .group(group)
        .channel(NioServerSocketChannel.class)
        .childOption(ChannelOption.TCP_NODELAY, true)
        .childOption(ChannelOption.AUTO_READ, false)
        .childHandler(
            new ChannelInitializer<SocketChannel>() {
              protected void initChannel(SocketChannel ch) {
                ch.pipeline()
                    .addLast(new IdleStateHandler(0, 0, 90))
                    .addLast(
                        new ByteToMessageDecoder() {
                          protected void decode(
                              ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
                            if (in.readableBytes() < 18) return;
                            byte[] header = new byte[Math.min(30, in.readableBytes())];
                            in.getBytes(in.readerIndex(), header);
                            int size = MettaMedia.length(header);
                            if (size < 0 || in.readableBytes() < size) return;
                            byte[] wire = new byte[size];
                            in.readBytes(wire);
                            out.add(wire);
                          }
                        })
                    .addLast(new Relay(expectedDevice, expectedChannel));
              }
            });
  }

  private final class Relay extends SimpleChannelInboundHandler<byte[]> {
    private final UUID expectedDevice;
    private final int expectedChannel;

    Relay(UUID expectedDevice, int expectedChannel) {
      this.expectedDevice = expectedDevice;
      this.expectedChannel = expectedChannel;
    }

    private Channel gateway;
    private UUID device;
    private String terminal;
    private final List<String> keys = new ArrayList<>();
    private final Map<Integer, java.io.ByteArrayOutputStream> audioParts = new HashMap<>();
    private final Map<Integer, Long> audioTimes = new HashMap<>();

    @Override
    public void channelActive(ChannelHandlerContext ctx) {
      if (expectedDevice != null) {
        var control = controls.current(expectedDevice);
        if (control == null
            || !(control.channel().remoteAddress()
                instanceof java.net.InetSocketAddress controlAddress)
            || !(ctx.channel().remoteAddress() instanceof java.net.InetSocketAddress mediaAddress)
            || !controlAddress.getAddress().equals(mediaAddress.getAddress())) {
          ctx.close();
          return;
        }
        device = expectedDevice;
        terminal = control.terminal();
        String k = key(device, expectedChannel);
        sessions.put(
            k,
            new MediaSession(
                device,
                terminal,
                expectedChannel,
                ctx.channel(),
                new AtomicInteger(),
                new AtomicLong(),
                true));
        keys.add(k);
        ctx.channel().config().setAutoRead(true);
        return;
      }
      ctx.channel().config().setAutoRead(false);
      new Bootstrap()
          .group(ctx.channel().eventLoop())
          .channel(NioSocketChannel.class)
          .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 5000)
          .handler(
              new ChannelInitializer<SocketChannel>() {
                protected void initChannel(SocketChannel ch) {
                  ch.pipeline()
                      .addLast(
                          new ChannelInboundHandlerAdapter() {
                            public void channelRead(ChannelHandlerContext upstream, Object msg) {
                              ctx.writeAndFlush(msg);
                            }

                            public void channelInactive(ChannelHandlerContext upstream) {
                              ctx.close();
                            }
                          });
                }
              })
          .connect(host, targetPort)
          .addListener(
              (ChannelFutureListener)
                  f -> {
                    if (f.isSuccess()) {
                      gateway = f.channel();
                      ctx.channel().config().setAutoRead(true);
                    } else ctx.close();
                  });
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, byte[] wire) {
      var packet = MettaMedia.decode(wire);
      if (device == null) {
        device = controls.resolve(packet.terminal());
        terminal = packet.terminal();
      }
      if(nativeControl(device))throw new IllegalArgumentException("Use managed recorder media sessions");
      var control = controls.current(device);
      if (control == null
          || !(control.channel().remoteAddress()
              instanceof java.net.InetSocketAddress controlAddress)
          || !(ctx.channel().remoteAddress() instanceof java.net.InetSocketAddress mediaAddress)
          || !controlAddress.getAddress().equals(mediaAddress.getAddress()))
        throw new IllegalArgumentException(
            "Media source does not match its authenticated camera connection");
      if (!controls.online(device)
          || !terminal.equals(packet.terminal())
          || packet.channel() < 1
          || packet.channel() > 37
          || expectedDevice != null && packet.channel() != expectedChannel)
        throw new IllegalArgumentException("Unexpected media session");
      if(mediaMetrics!=null)mediaMetrics.received(device,packet);
      if (packet.dataType() == 4) audioBuffer.accept(device, packet);
      if (packet.dataType() == 3) {
        if (packet.fragment() == 0) audioBuffer.accept(device, packet);
        else if (packet.fragment() == 1) {
          var buffer = new java.io.ByteArrayOutputStream();
          buffer.writeBytes(packet.body());
          audioParts.put(packet.channel(), buffer);
          audioTimes.put(packet.channel(), packet.timestamp());
        } else {
          var buffer = audioParts.get(packet.channel());
          if (buffer != null
              && Objects.equals(audioTimes.get(packet.channel()), packet.timestamp())) {
            if (buffer.size() + packet.body().length > 65536)
              throw new IllegalArgumentException("Audio frame too large");
            buffer.writeBytes(packet.body());
            if (packet.fragment() == 2) {
              audioBuffer.accept(
                  device,
                  new MettaMedia.Packet(
                      packet.terminal(),
                      packet.channel(),
                      packet.payloadType(),
                      3,
                      0,
                      packet.sequence(),
                      packet.timestamp(),
                      buffer.toByteArray()));
              audioParts.remove(packet.channel());
              audioTimes.remove(packet.channel());
            }
          }
        }
      }
      String k = key(device, packet.channel());
      sessions.compute(
          k,
          (key, old) ->
              leases.containsKey(k)
                  ? old
                  : old != null
                          && (old.channel() == ctx.channel()
                              || old.audio() && old.channel().isActive() && packet.dataType() != 3)
                      ? old
                      : new MediaSession(
                          device,
                          terminal,
                          packet.channel(),
                          ctx.channel(),
                          new AtomicInteger(),
                          new AtomicLong(),
                          packet.dataType() == 3));
      if (!keys.contains(k)) keys.add(k);
      if (packet.dataType() <= 2) {
        if (gateway == null || !gateway.isWritable())
          throw new IllegalStateException("Media gateway backpressure");
        gateway.writeAndFlush(Unpooled.wrappedBuffer(wire));
      }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
      for (String k : keys)
        sessions.computeIfPresent(k, (name, s) -> s.channel() == ctx.channel() ? null : s);
      if (gateway != null) gateway.close();
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable e) {
      ctx.close();
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object event) {
      if (event instanceof IdleStateEvent) ctx.close();
    }
  }

  @Override
  public void destroy() {
    leases.values().forEach(l -> l.listener().close());
    leases.clear();
    if (listener != null) listener.close();
    if (group != null) group.shutdownGracefully();
  }
}
