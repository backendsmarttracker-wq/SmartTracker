package com.trackpro.mettax;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.netty.channel.Channel;
import java.io.*;
import java.net.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class MettaVoiceTest {
  private static int port() throws IOException {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }

  @Test
  void broadcastAudioIsSentEvenWhenCameraHasNotSentAnInitialMediaPacket() throws Exception {
    UUID device = UUID.randomUUID();
    Channel control = mock(Channel.class);
    when(control.isActive()).thenReturn(true);
    when(control.remoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 40000));
    var connections = new MettaConnections();
    connections.authenticated(new MettaConnections.Session(device, "105045133913", -1, control));
    var media =
        new MettaMediaServer(connections, new MettaAudioBuffer(), port(), "127.0.0.1", port());
    int voice = port();
    ReflectionTestUtils.setField(media, "voiceStart", voice);
    ReflectionTestUtils.setField(media, "voiceEnd", voice);
    media.afterPropertiesSet();
    try {
      assertThat(media.reserve(device, 1)).isEqualTo(voice);
      try (Socket camera = new Socket("127.0.0.1", voice)) {
        camera.setSoTimeout(3000);
        long until = System.nanoTime() + 3_000_000_000L;
        boolean sent = false;
        while (!sent && System.nanoTime() < until) {
          try {
            media.audio(device, 1, new byte[] {0, 0, 0, 0});
            sent = true;
          } catch (IllegalStateException e) {
            Thread.sleep(10);
          }
        }
        assertThat(sent).isTrue();
        byte[] packet = camera.getInputStream().readNBytes(28);
        var decoded = MettaMedia.decode(packet);
        assertThat(decoded.terminal()).isEqualTo("105045133913");
        assertThat(decoded.payloadType()).isEqualTo(6);
        assertThat(decoded.timestamp()).isZero();
        assertThat(decoded.body()).containsExactly((byte) 0xd5, (byte) 0xd5);
        media.release(device, 1);
      }
    } finally {
      media.destroy();
    }
  }

  @Test
  void authenticatedVideoPacketsReachTheExistingGatewayUnchanged() throws Exception {
    UUID device = UUID.randomUUID();
    Channel control = mock(Channel.class);
    when(control.isActive()).thenReturn(true);
    when(control.remoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 40000));
    var connections = new MettaConnections();
    connections.authenticated(new MettaConnections.Session(device, "105045133913", -1, control));
    byte[] wire =
        new MettaCodec.Writer()
            .u32(0x30316364)
            .u8(0x81)
            .u8(0xe2)
            .u16(0)
            .bytes(MettaCodec.bcdDigits("105045133913", 6))
            .u8(1)
            .u8(0)
            .u64(100)
            .u16(0)
            .u16(40)
            .u16(4)
            .bytes(new byte[] {0, 0, 0, 1})
            .array();
    var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
    try (ServerSocket gateway = new ServerSocket(0)) {
      var received =
          executor.submit(
              () -> {
                try (Socket socket = gateway.accept()) {
                  socket.setSoTimeout(3000);
                  return socket.getInputStream().readNBytes(wire.length);
                }
              });
      int shared = port();
      var media =
          new MettaMediaServer(
              connections, new MettaAudioBuffer(), shared, "127.0.0.1", gateway.getLocalPort());
      media.afterPropertiesSet();
      try (Socket camera = new Socket("127.0.0.1", shared)) {
        camera.getOutputStream().write(wire);
        camera.getOutputStream().flush();
        assertThat(received.get(5, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(wire);
      } finally {
        media.destroy();
      }
    } finally {
      executor.shutdownNow();
    }
  }
}
