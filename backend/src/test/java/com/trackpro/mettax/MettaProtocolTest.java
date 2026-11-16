package com.trackpro.mettax;

import static com.trackpro.mettax.MettaCodec.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.*;
import org.junit.jupiter.api.Test;

class MettaProtocolTest {
  private final ObjectMapper json = new ObjectMapper();

  @Test
  void vendorHeartbeatAndAuthenticationVectorsDecodeExactly() {
    var heartbeat = decode(HexFormat.of().parseHex("7e00020000478070000205041ea87e"));
    assertThat(heartbeat.id()).isEqualTo(2);
    assertThat(heartbeat.terminal()).isEqualTo("478070000205");
    assertThat(heartbeat.body()).isEmpty();
    var auth =
        decode(HexFormat.of().parseHex("7e0102000c1050451339130004313035303435313333393133387e"));
    assertThat(new String(auth.body(), GBK)).isEqualTo("105045133913");
    assertThat(encode(auth))
        .isEqualTo(
            HexFormat.of().parseHex("7e0102000c1050451339130004313035303435313333393133387e"));
  }

  @Test
  void framingEscapesChecksumAndSupportsExtendedHeaders() {
    for (int version : new int[] {-1, 1}) {
      var m =
          new Message(
              0x8900,
              version < 0 ? "105045133913" : "00000000105045133913",
              511,
              version,
              2,
              1,
              new byte[] {0x7d, 0x7e, 0});
      var decoded = decode(encode(m));
      assertThat(decoded.body()).containsExactly((byte) 0x7d, (byte) 0x7e, (byte) 0);
      assertThat(decoded.version()).isEqualTo(version);
      assertThat(decoded.total()).isEqualTo(2);
      assertThat(decoded.part()).isEqualTo(1);
    }
  }

  @Test
  void checksumAndLengthsAreValidated() {
    byte[] b = encode(new Message(2, "105045133913", 1, -1, 1, 1, new byte[0]));
    b[2] ^= 1;
    assertThatThrownBy(() -> decode(b)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> decode(new byte[] {0x7e, 0x7d, 3, 0x7e}))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void wireDecoderWaitsForPartialFramesAndBoundsAttachmentData() {
    var channel = new EmbeddedChannel(new MettaWireDecoder());
    byte[] wire = encode(new Message(2, "105045133913", 1, -1, 1, 1, new byte[0]));
    assertThat(channel.writeInbound(Unpooled.wrappedBuffer(Arrays.copyOf(wire, 4)))).isFalse();
    assertThat(
            channel.writeInbound(Unpooled.wrappedBuffer(Arrays.copyOfRange(wire, 4, wire.length))))
        .isTrue();
    assertThat((byte[]) channel.readInbound()).isEqualTo(wire);
    channel.finishAndReleaseAll();
  }

  @Test
  void fragmentAssemblyHandlesOutOfOrderDuplicatesAndConflicts() {
    var a = new MettaAssembly();
    var one = new Message(0x1205, "105045133913", 1, -1, 2, 1, new byte[] {1});
    var two = new Message(0x1205, "105045133913", 1, -1, 2, 2, new byte[] {2});
    assertThat(a.accept(two)).isNull();
    assertThat(a.accept(two)).isNull();
    assertThat(a.accept(one).body()).containsExactly((byte) 1, (byte) 2);
    a.accept(one);
    assertThatThrownBy(
            () -> a.accept(new Message(one.id(), one.terminal(), 1, -1, 2, 1, new byte[] {3})))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void snapshotAndQueryBodiesMatchVendorExamples() throws Exception {
    var capture = MettaCommands.encode("capture", json.readTree("{\"channel\":2}"));
    assertThat(HexFormat.of().formatHex(capture.body())).isEqualTo("020001000000040580404080");
    var query =
        MettaCommands.encode(
            "recordings",
            json.readTree(
                "{\"channel\":1,\"startTime\":\"2025-03-05T00:00:00\",\"endTime\":\"2025-03-05T23:59:59\"}"));
    assertThat(HexFormat.of().formatHex(query.body()))
        .isEqualTo("012503050000002503052359590000000000000000000000");
  }

  @Test
  void allDocumentedCommandsHaveTypedBodies() throws Exception {
    for (var capability : MettaCommands.CATALOG) {
      var args = json.createObjectNode();
      args.put("host", "api.smarttracker.cloud");
      args.remove("host");
      if (capability.fields().stream().anyMatch(f -> f.name().equals("host")))
        args.put("host", "api.smarttracker.cloud");
      if (capability.key().equals("text")) args.put("text", "Camera check");
      if (capability.key().equals("attachments")) {
        args.put("identifierHex", "00000000000000250226112234000500");
        args.put("alertNumber", "test_1");
      }
      assertThat(MettaCommands.encode(capability.key(), args).body()).isNotEmpty();
    }
  }

  @Test
  void invalidArgumentsCannotGenerateCommands() throws Exception {
    for (String body :
        List.of(
            "{\"channel\":38}",
            "{\"startTime\":\"2025-04-01T00:00\",\"endTime\":\"2025-03-01T00:00\"}",
            "{\"alarmMask\":\"10000000000000000\"}",
            "{\"unknown\":1}")) {
      var args = json.readTree(body);
      assertThatThrownBy(() -> MettaCommands.encode("recordings", args))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> MettaCommands.encode("relay", json.readTree("{\"command\":3}")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void recordingListPreservesLargeUnsignedFileSizes() {
    byte[] body =
        new Writer()
            .u16(77)
            .u32(1)
            .u8(2)
            .bytes(time("2025-03-05T10:00:00"))
            .bytes(time("2025-03-05T10:05:00"))
            .u64(Long.MIN_VALUE)
            .u8(2)
            .u8(1)
            .u8(1)
            .u32(4_000_000_000L)
            .array();
    var report = MettaReports.decode(0x1205, body);
    var rows = (List<?>) report.data().get("recordings");
    assertThat(((Map<?, ?>) rows.get(0)).get("size")).isEqualTo(4_000_000_000L);
    assertThat(report.data().get("responseSequence")).isEqualTo(77);
  }

  @Test
  void locationUnitsSignsAndExplicitHardwareStates() {
    byte[] body =
        new Writer()
            .u32(256)
            .u32(1 | 2 | 4 | 8)
            .u32(6_500_000)
            .u32(3_300_000)
            .u16(30)
            .u16(403)
            .u16(180)
            .bytes(time("2026-11-04T12:30:00"))
            .u8(0x31)
            .u8(1)
            .u8(2)
            .u8(1)
            .u8(4)
            .u32(1234)
            .array();
    var p = MettaReports.location(body);
    assertThat(p)
        .containsEntry("latitude", -6.5)
        .containsEntry("longitude", -3.3)
        .containsEntry("speed", 40.3)
        .containsEntry("powerCut", true)
        .containsEntry("satellites", 2)
        .containsEntry("odometerM", 123400L);
  }

  @Test
  void dmsAndAdasIdentifiersArePreserved() {
    byte[] identifier = HexFormat.of().parseHex("00000000000000250226112234000500");
    byte[] extra =
        new Writer()
            .u32(100)
            .u8(1)
            .u8(8)
            .u8(2)
            .bytes(new byte[5])
            .u8(50)
            .u16(20)
            .u32(6_500_000)
            .u32(3_300_000)
            .bytes(time("2026-11-04T12:30:00"))
            .u16(0)
            .bytes(identifier)
            .array();
    byte[] location =
        new Writer()
            .u32(0)
            .u32(2)
            .u32(6_500_000)
            .u32(3_300_000)
            .u16(20)
            .u16(500)
            .u16(0)
            .bytes(time("2026-11-04T12:30:00"))
            .u8(0x65)
            .u8(extra.length)
            .bytes(extra)
            .array();
    var p = MettaReports.location(location);
    var alert = (Map<?, ?>) ((List<?>) p.get("extendedAlerts")).get(0);
    assertThat(alert.get("type")).isEqualTo("SEAT_BELT");
    assertThat(alert.get("identifierHex")).isEqualTo(HexFormat.of().formatHex(identifier));
  }

  @Test
  void g711AndMediaPacketsMatchKnownSilenceAndHeader() {
    assertThat(MettaMedia.alaw((short) 0)).isEqualTo((byte) 0xd5);
    assertThat(MettaAudioBuffer.decodeAlaw((byte) 0xd5)).isEqualTo((short) 8);
    assertThat(MettaAudioBuffer.decodeUlaw((byte) 0xff)).isZero();
    var packet =
        MettaMedia.decode(MettaMedia.audio("105045133913", 1, 7, 1234, new byte[] {0, 0, 0, 0}));
    assertThat(packet.payloadType()).isEqualTo(6);
    assertThat(packet.dataType()).isEqualTo(3);
    assertThat(packet.timestamp()).isEqualTo(1234);
    assertThat(packet.body()).containsExactly((byte) 0xd5, (byte) 0xd5);
  }

  @Test
  void maximumLengthTextIsFragmentedWithoutLosingBytes() throws Exception {
    var args = json.createObjectNode().put("text", "A".repeat(1024));
    var encoded = MettaCommands.encode("text", args);
    var registry = new MettaConnections();
    UUID id = UUID.randomUUID();
    var channel = new EmbeddedChannel();
    var session = new MettaConnections.Session(id, "105045133913", -1, channel);
    registry.authenticated(session);
    try {
      var sent = registry.send(id, encoded.messageId(), 32768, encoded.body());
      channel.runPendingTasks();
      sent.toCompletableFuture().get();
      var assembly = new MettaAssembly();
      Message complete = null;
      for (int i = 0; i < 2; i++) {
        io.netty.buffer.ByteBuf bytes = channel.readOutbound();
        byte[] wire = new byte[bytes.readableBytes()];
        bytes.readBytes(wire);
        bytes.release();
        complete = assembly.accept(decode(wire));
      }
      assertThat(complete.body()).isEqualTo(encoded.body());
    } finally {
      registry.disconnected(session);
      channel.finishAndReleaseAll();
    }
  }

  @Test
  void audioListenersAndPassthroughDataHaveIndependentCursors() {
    var buffer = new MettaAudioBuffer();
    UUID id = UUID.randomUUID();
    buffer.accept(
        id, new MettaMedia.Packet("105045133913", 1, 6, 3, 0, 0, 100, new byte[] {(byte) 0xd5}));
    var first = buffer.read(id, 1, 0);
    assertThat(first).hasSize(1);
    assertThat(buffer.read(id, 1, 0)).isEqualTo(first);
    assertThat(buffer.read(UUID.randomUUID(), 1, 0)).isEmpty();
    buffer.accept(id, new MettaMedia.Packet("105045133913", 1, 0, 4, 1, 1, 0, new byte[] {1, 2}));
    assertThat(buffer.data(id, 1, 0)).hasSize(1);
    assertThat(buffer.data(id, 1, 0).get(0).fragment()).isEqualTo(1);
    assertThat(buffer.read(id, 1, 0)).hasSize(1);
  }

  @Test
  void captureTelemetryRecordUsesChecksumAndSignedAcceleration() {
    byte[] point =
        new Writer()
            .u32(0)
            .u32(2)
            .u32(6_500_000)
            .u32(3_300_000)
            .u16(20)
            .u16(100)
            .u16(0)
            .bytes(time("2026-11-04T12:30:00"))
            .array();
    byte[] record =
        new Writer()
            .u32(1)
            .u32(1)
            .bytes(point)
            .u16(65536 - 125)
            .u16(0)
            .u16(100)
            .bytes(new byte[22])
            .array();
    assertThat(record).hasSize(64);
    int sum = 0;
    for (int i = 0; i < 63; i++) sum += record[i] & 255;
    record[63] = (byte) sum;
    var decoded = MettaReports.attachmentTelemetry(record);
    assertThat(decoded.get("accelerationG")).isEqualTo(List.of(-1.25, 0.0, 1.0));
    record[40] ^= 1;
    assertThatThrownBy(() -> MettaReports.attachmentTelemetry(record))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void unresolvedAndDuplicateIdentifiersCannotBeAttributedToAnotherCamera() {
    var devices = org.mockito.Mockito.mock(com.trackpro.repository.DeviceRepository.class);
    var invalid = org.mockito.Mockito.mock(com.trackpro.model.DeviceEntity.class);
    var camera = org.mockito.Mockito.mock(com.trackpro.model.DeviceEntity.class);
    var duplicate = org.mockito.Mockito.mock(com.trackpro.model.DeviceEntity.class);
    UUID id = UUID.randomUUID();
    org.mockito.Mockito.when(camera.getSerialNo()).thenReturn("105045133913");
    org.mockito.Mockito.when(camera.getId()).thenReturn(id);
    org.mockito.Mockito.when(duplicate.getSerialNo()).thenReturn("105045133913");
    org.mockito.Mockito.when(duplicate.getId()).thenReturn(UUID.randomUUID());
    var reports = new MettaReportService(devices, null, null, null, null, null, null, "UTC");
    org.mockito.Mockito.when(devices.findByDeviceTypeIgnoreCase("Dashcam"))
        .thenReturn(List.of(invalid, camera));
    assertThat(reports.resolve("105045133913")).isEqualTo(id);
    org.mockito.Mockito.when(devices.findByDeviceTypeIgnoreCase("Dashcam"))
        .thenReturn(List.of(camera, duplicate));
    assertThatThrownBy(() -> reports.resolve("105045133913"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
