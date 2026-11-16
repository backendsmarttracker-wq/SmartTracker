package com.trackpro.mettax;

import static com.trackpro.mettax.MettaCodec.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class MettaServerTest {
  @TempDir Path directory;

  private static int port() throws IOException {
    try (ServerSocket s = new ServerSocket(0)) {
      return s.getLocalPort();
    }
  }

  private static void send(Socket socket, int id, int sequence, byte[] body) throws IOException {
    socket
        .getOutputStream()
        .write(encode(new Message(id, "105045133913", sequence, -1, 1, 1, body)));
    socket.getOutputStream().flush();
  }

  private static Message read(Socket socket) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    int b;
    do {
      b = socket.getInputStream().read();
      if (b < 0) throw new EOFException();
    } while (b != 0x7e);
    bytes.write(b);
    do {
      b = socket.getInputStream().read();
      if (b < 0) throw new EOFException();
      bytes.write(b);
    } while (b != 0x7e);
    return decode(bytes.toByteArray());
  }

  @Test
  void authenticatedControlConnectionDeliversCommandsAndCapturesReplies() throws Exception {
    UUID id = UUID.randomUUID();
    var registry = new MettaConnections();
    var reports = mock(MettaReportService.class);
    when(reports.resolve("105045133913")).thenReturn(id);
    var files = new MettaFiles(directory.toString(), new ObjectMapper());
    int control = port(), attachment = port();
    try (ServerSocket upstream = new ServerSocket(0)) {
      var executor = Executors.newSingleThreadExecutor();
      Future<?> gateway =
          executor.submit(
              () -> {
                try (Socket s = upstream.accept()) {
                  s.setSoTimeout(5000);
                  var auth = read(s);
                  send(s, 0x8001, 1, new Writer().u16(auth.sequence()).u16(0x0102).u8(0).array());
                  while (s.getInputStream().read() != -1) {}
                } catch (IOException e) {
                  throw new UncheckedIOException(e);
                }
              });
      var server =
          new MettaServer(
              registry, reports, files, control, attachment, "127.0.0.1", upstream.getLocalPort());
      server.afterPropertiesSet();
      try (Socket camera = new Socket("127.0.0.1", control)) {
        camera.setSoTimeout(5000);
        send(camera, 0x0102, 10, "105045133913".getBytes(GBK));
        assertThat(read(camera).id()).isEqualTo(0x8001);
        assertThat(registry.online(id)).isTrue();
        int sequence = registry.sequence(id);
        registry
            .send(id, 0x9205, sequence, new byte[24])
            .toCompletableFuture()
            .get(5, TimeUnit.SECONDS);
        assertThat(read(camera).id()).isEqualTo(0x9205);
        byte[] list = new Writer().u16(sequence).u32(0).array();
        send(camera, 0x1205, 11, list);
        assertThat(read(camera).id()).isEqualTo(0x8001);
        verify(reports, timeout(2000))
            .accept(eq(id), argThat(m -> m.id() == 0x1205 && Arrays.equals(m.body(), list)));
      } finally {
        server.destroy();
        executor.shutdownNow();
      }
      gateway.get(5, TimeUnit.SECONDS);
    }
  }

  @Test
  void announcedAttachmentIsStoredAndAcknowledgedOverRealTcp() throws Exception {
    UUID id = UUID.randomUUID();
    var registry = new MettaConnections();
    var reports = mock(MettaReportService.class);
    when(reports.resolve("105045133913")).thenReturn(id);
    var files = new MettaFiles(directory.toString(), new ObjectMapper());
    byte[] identifier = new byte[16];
    files.authorize(id, "alert123", HexFormat.of().formatHex(identifier));
    int control = port(), attachment = port();
    var server =
        new MettaServer(registry, reports, files, control, attachment, "127.0.0.1", port());
    server.afterPropertiesSet();
    try (Socket camera = new Socket("127.0.0.1", attachment)) {
      camera.setSoTimeout(5000);
      String name = "test.jpg";
      byte[] number = Arrays.copyOf("alert123".getBytes(GBK), 32);
      send(
          camera,
          0x1210,
          1,
          new Writer()
              .bytes(new byte[7])
              .bytes(identifier)
              .bytes(number)
              .u8(0)
              .u8(1)
              .string8(name)
              .u32(3)
              .array());
      assertThat(read(camera).id()).isEqualTo(0x8001);
      send(camera, 0x1211, 2, new Writer().string8(name).u8(0).u32(3).array());
      assertThat(read(camera).id()).isEqualTo(0x8001);
      camera
          .getOutputStream()
          .write(
              new Writer()
                  .u32(0x30316364)
                  .bytes(Arrays.copyOf(name.getBytes(GBK), 50))
                  .u32(0)
                  .u32(3)
                  .bytes(new byte[] {1, 2, 3})
                  .array());
      send(camera, 0x1212, 3, new Writer().string8(name).u8(0).u32(3).array());
      var done = read(camera);
      assertThat(done.id()).isEqualTo(0x9212);
      Reader result = new Reader(done.body());
      assertThat(result.string8()).isEqualTo(name);
      result.u8();
      assertThat(result.u8()).isZero();
      verify(reports, timeout(2000))
          .saveEvent(
              eq(id),
              eq("ATTACHMENT_READY"),
              argThat(data -> data.get("name").equals(name)),
              eq(0x1212),
              eq(3));
    } finally {
      server.destroy();
    }
  }
}
