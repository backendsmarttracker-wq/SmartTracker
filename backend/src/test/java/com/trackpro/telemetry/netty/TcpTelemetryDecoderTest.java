package com.trackpro.telemetry.netty;

import static org.assertj.core.api.Assertions.assertThat;

import com.trackpro.telemetry.DeviceFrame;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TcpTelemetryDecoderTest {

    @Test
    void acknowledgesCapturedGt06LoginWithProtocolCrc() {
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());

        channel.writeInbound(Unpooled.wrappedBuffer(new byte[]{
                0x78, 0x78, 0x0D, 0x01,
                0x03, 0x57, 0x44, 0x51, 0x01, 0x17, 0x56, (byte) 0x99,
                0x00, 0x4F, 0x14, 0x66, 0x0D, 0x0A
        }));

        ByteBuf response = channel.readOutbound();
        byte[] actual = new byte[response.readableBytes()];
        response.readBytes(actual);
        assertThat(actual).containsExactly(
                0x78, 0x78, 0x05, 0x01, 0x00, 0x4F, 0x72, (byte) 0xA6, 0x0D, 0x0A
        );
    }

    @Test
    void decodesTeltonikaLoginAndCodec8AvlPacket() {
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());

        ByteBuf login = Unpooled.buffer();
        login.writeShort(15);
        login.writeCharSequence("356307042441013", StandardCharsets.US_ASCII);
        channel.writeInbound(login);

        ByteBuf ack = channel.readOutbound();
        assertThat(ack.readUnsignedByte()).isEqualTo((short) 1);

        ByteBuf avlData = Unpooled.buffer();
        avlData.writeByte(0x08);
        avlData.writeByte(0x01);
        avlData.writeLong(Instant.parse("2026-07-30T08:15:30Z").toEpochMilli());
        avlData.writeByte(0);
        avlData.writeInt(33792000);
        avlData.writeInt(65244000);
        avlData.writeShort(42);
        avlData.writeShort(180);
        avlData.writeByte(11);
        avlData.writeShort(64);
        avlData.writeByte(239);
        avlData.writeByte(8);
        avlData.writeByte(3);
        avlData.writeByte(239);
        avlData.writeByte(1);
        avlData.writeByte(240);
        avlData.writeByte(1);
        avlData.writeByte(21);
        avlData.writeByte(4);
        avlData.writeByte(3);
        avlData.writeByte(66);
        avlData.writeShort(14320);
        avlData.writeByte(67);
        avlData.writeShort(3980);
        avlData.writeByte(24);
        avlData.writeShort(65);
        avlData.writeByte(2);
        avlData.writeByte(16);
        avlData.writeInt(123456);
        avlData.writeByte(199);
        avlData.writeInt(4321);
        avlData.writeByte(0);
        avlData.writeByte(1);

        ByteBuf packet = Unpooled.buffer();
        packet.writeInt(0);
        packet.writeInt(avlData.readableBytes());
        packet.writeBytes(avlData.copy());
        packet.writeInt(ProtocolChecks.ibm(avlData,avlData.readerIndex(),avlData.readableBytes()));
        channel.writeInbound(packet);

        DeviceFrame frame = readFrame(channel);
        assertThat(frame).isNotNull();
        assertThat(frame.imei()).isEqualTo("356307042441013");
        assertThat(frame.latitude()).isEqualTo(6.5244);
        assertThat(frame.longitude()).isEqualTo(3.3792);
        assertThat(frame.speedKph()).isEqualTo(64.0);
        assertThat(frame.headingDeg()).isEqualTo(180.0);
        assertThat(frame.satellites()).isEqualTo(11);
        assertThat(frame.gpsFix()).isTrue();
        assertThat(frame.ignition()).isTrue();
        assertThat(frame.voltageMv()).isEqualTo(14320);
        assertThat(frame.gsmSignal()).isEqualTo(4);
        assertThat(frame.odometerM()).isEqualTo(123456);
        assertThat(frame.rawPayload()).contains("movement=true", "internalBatteryMv=3980");

        assertThat((Object)channel.readOutbound()).isNull();
    }

    @Test
    void decodesQueclinkGtFriLocationReport() {
        String report = "+RESP:GTFRI,020102,867844003012345,,10,1,1,1.0,43.5,91,15.2,3.3792,6.5244,20260730081530,0732,0001,ABCD,1234$";

        DeviceFrame frame = TcpTelemetryDecoder.parseQueclink(report);

        assertThat(frame).isNotNull();
        assertThat(frame.imei()).isEqualTo("867844003012345");
        assertThat(frame.latitude()).isEqualTo(6.5244);
        assertThat(frame.longitude()).isEqualTo(3.3792);
        assertThat(frame.speedKph()).isEqualTo(43.5);
        assertThat(frame.headingDeg()).isEqualTo(91.0);
        assertThat(frame.altitudeM()).isEqualTo(15.2);
        assertThat(frame.eventTime()).isEqualTo(Instant.parse("2026-07-30T08:15:30Z"));
    }

    @Test
    void decodesGt06Protocol22LocationPackets() {
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());

        ByteBuf loginData = Unpooled.buffer();
        loginData.writeBytes(new byte[]{0x03, 0x57, 0x44, 0x51, 0x01, 0x46, 0x76, 0x41});
        channel.writeInbound(gt06Frame(0x01, loginData));

        ByteBuf gpsData = Unpooled.buffer();
        gpsData.writeBytes(new byte[]{0x1A, 0x07, 0x1E, 0x0B, 0x28, 0x00});
        gpsData.writeByte(0xC9);
        gpsData.writeInt((int) Math.round(6.653563 * 1_800_000));
        gpsData.writeInt((int) Math.round(3.337887 * 1_800_000));
        gpsData.writeByte(0);
        gpsData.writeShort(0x0400);
        gpsData.writeZero(8);
        channel.writeInbound(gt06Frame(0x22, gpsData));

        DeviceFrame frame = readFrame(channel);
        assertThat(frame).isNotNull();
        assertThat(frame.imei()).isEqualTo("357445101467641");
        assertThat(frame.latitude()).isCloseTo(6.653563, withinGpsTolerance());
        assertThat(frame.longitude()).isCloseTo(3.337887, withinGpsTolerance());
        assertThat(frame.speedKph()).isEqualTo(0.0);
        assertThat(frame.satellites()).isEqualTo(9);
    }

    @Test
    void decodesGt06HeartbeatIgnitionStatus() {
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());

        ByteBuf loginData = Unpooled.buffer();
        loginData.writeBytes(new byte[]{0x03, 0x57, 0x44, 0x51, 0x01, 0x46, 0x76, 0x41});
        channel.writeInbound(gt06Frame(0x01, loginData));
        channel.readOutbound();

        ByteBuf heartbeatData = Unpooled.buffer();
        heartbeatData.writeByte(0x02);
        heartbeatData.writeByte(0x06);
        heartbeatData.writeByte(0x04);
        heartbeatData.writeShort(0x0002);
        channel.writeInbound(gt06Frame(0x13, heartbeatData));

        DeviceFrame frame = readFrame(channel);
        assertThat(frame).isNotNull();
        assertThat(frame.imei()).isEqualTo("357445101467641");
        assertThat(frame.ignition()).isTrue();
        assertThat(frame.voltageMv()).isNull();
        assertThat(frame.gsmSignal()).isEqualTo(4);
    }

    @Test
    void gt06LocationRecordsCarryTheLastReportedAccInsteadOfReadingCourseBits() {
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());
        channel.writeInbound(gt06Frame(0x01, Unpooled.wrappedBuffer(new byte[]{0x03, 0x57, 0x44, 0x51, 0x01, 0x46, 0x76, 0x41})));
        io.netty.util.ReferenceCountUtil.release(channel.readOutbound());
        // Captured 26-byte GPS+LBS (0x12) record at 16 km/h: no ACC field, course word bit 15 clear.
        byte[] moving = java.util.HexFormat.of().parseHex("1a0b150f3b11cb00bbdf6a006b75f4101506026d1e327c00f201");
        byte[] parked = moving.clone();
        parked[15] = 0;

        channel.writeInbound(gt06Frame(0x12, Unpooled.wrappedBuffer(moving)));
        assertThat(readFrame(channel).ignition()).as("no ACC reported yet").isNull();

        channel.writeInbound(gt06Frame(0x13, Unpooled.wrappedBuffer(new byte[]{0x02, 6, 4, 0, 2})));
        readFrame(channel);
        channel.writeInbound(gt06Frame(0x12, Unpooled.wrappedBuffer(moving)));
        assertThat(readFrame(channel).ignition()).as("ACC on from the heartbeat").isTrue();

        channel.writeInbound(gt06Frame(0x13, Unpooled.wrappedBuffer(new byte[]{0x00, 6, 4, 0, 2})));
        readFrame(channel);
        channel.writeInbound(gt06Frame(0x12, Unpooled.wrappedBuffer(moving)));
        assertThat(readFrame(channel).ignition()).as("a stale ACC off never claims a moving vehicle's engine is off").isNull();
        channel.writeInbound(gt06Frame(0x12, Unpooled.wrappedBuffer(parked)));
        assertThat(readFrame(channel).ignition()).as("parked with ACC off").isFalse();
        channel.finishAndReleaseAll();
    }

    @Test
    void decodesPowerCutAlarmFromHeartbeatStatus() {
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());
        channel.writeInbound(gt06Frame(0x01, Unpooled.wrappedBuffer(new byte[]{0x03, 0x57, 0x44, 0x51, 0x01, 0x46, 0x76, 0x41})));
        io.netty.util.ReferenceCountUtil.release(channel.readOutbound());
        channel.writeInbound(gt06Frame(0x13, Unpooled.wrappedBuffer(new byte[]{0x12, 6, 4, 0, 2})));
        DeviceFrame frame = readFrame(channel);
        assertThat(frame.powerCut()).isTrue();
        assertThat(frame.voltageMv()).isNull();
        channel.finishAndReleaseAll();
    }

    @Test
    void notChargingDoesNotMeanPowerCut() {
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());
        channel.writeInbound(gt06Frame(0x01, Unpooled.wrappedBuffer(new byte[]{0x03, 0x57, 0x44, 0x51, 0x01, 0x46, 0x76, 0x41})));
        io.netty.util.ReferenceCountUtil.release(channel.readOutbound());
        channel.writeInbound(gt06Frame(0x13, Unpooled.wrappedBuffer(new byte[]{0x02, 6, 4, 0, 2})));
        DeviceFrame frame = readFrame(channel);
        assertThat(frame.powerCut()).isFalse();
        channel.finishAndReleaseAll();
    }

    @Test
    void decodesStandardGt06PowerCutAlarmAndAcknowledgesIt() {
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());
        channel.writeInbound(gt06Frame(0x01, Unpooled.wrappedBuffer(new byte[]{0x03, 0x57, 0x44, 0x51, 0x01, 0x46, 0x76, 0x41})));
        io.netty.util.ReferenceCountUtil.release(channel.readOutbound());
        ByteBuf data = Unpooled.buffer();
        data.writeBytes(new byte[]{26, 11, 4, 12, 0, 0, (byte) 0x82});
        data.writeInt(11976413); data.writeInt(6008197); data.writeByte(0); data.writeShort(0x0400);
        data.writeByte(9); data.writeZero(8); // Standard length-prefixed LBS block.
        data.writeBytes(new byte[]{0x12, 6, 4, 2, 1});
        channel.writeInbound(gt06Frame(0x16, data));
        DeviceFrame frame = readFrame(channel);
        assertThat(frame.powerCut()).isTrue();
        assertThat(frame.satellites()).isEqualTo(2);
        assertThat((Object)channel.readOutbound()).isNull();
        channel.finishAndReleaseAll();
    }

    @Test
    void gt06CourseStatusPositionedBitSetsGpsFixAndAnUnpositionedFixRaisesGpsLoss() {
        for (int status : new int[]{0x1400, 0x0400}) {
            EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());
            channel.writeInbound(gt06Frame(0x01, Unpooled.wrappedBuffer(new byte[]{0x03, 0x57, 0x44, 0x51, 0x01, 0x46, 0x76, 0x41})));
            io.netty.util.ReferenceCountUtil.release(channel.readOutbound());
            ByteBuf gpsData = Unpooled.buffer();
            gpsData.writeBytes(new byte[]{0x1A, 0x07, 0x1E, 0x0B, 0x28, 0x00});
            gpsData.writeByte(0xC9);
            gpsData.writeInt((int) Math.round(6.653563 * 1_800_000));
            gpsData.writeInt((int) Math.round(3.337887 * 1_800_000));
            gpsData.writeByte(0);
            gpsData.writeShort(status);
            gpsData.writeZero(8);
            channel.writeInbound(gt06Frame(0x12, gpsData));
            DeviceFrame frame = readFrame(channel);
            boolean positioned = status == 0x1400;
            assertThat(frame.gpsFix()).isEqualTo(positioned);
            assertThat(frame.latitude()).isCloseTo(6.653563, withinGpsTolerance());

            var device = new com.trackpro.model.DeviceEntity();
            device.setId(java.util.UUID.randomUUID());
            var events = new com.trackpro.alert.rules.PowerHardwareRule().evaluate(frame, null, device, org.mockito.Mockito.mock(com.trackpro.alert.rules.AlertRuleContext.class));
            assertThat(events.stream().anyMatch(event -> event.alertType() == com.trackpro.alert.AlertType.GPS_SIGNAL_LOSS)).isEqualTo(!positioned);
            channel.finishAndReleaseAll();
        }
    }

    @Test
    void teltonikaRecordsWithoutSatellitesOrCoordinatesAreInvalidFixes() {
        assertThat(TcpTelemetryDecoder.teltonikaFix(11, 65244000, 33792000)).isTrue();
        assertThat(TcpTelemetryDecoder.teltonikaFix(0, 65244000, 33792000)).isFalse();
        assertThat(TcpTelemetryDecoder.teltonikaFix(7, 0, 0)).isFalse();
    }

    @Test
    void gt06HeartbeatCarriesNoDeviceTimeSoItIsStampedAtReceipt() {
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());
        channel.writeInbound(gt06Frame(0x01, Unpooled.wrappedBuffer(new byte[]{0x03, 0x57, 0x44, 0x51, 0x01, 0x46, 0x76, 0x41})));
        io.netty.util.ReferenceCountUtil.release(channel.readOutbound());
        channel.writeInbound(gt06Frame(0x13, Unpooled.wrappedBuffer(new byte[]{0x02, 6, 4, 0, 2})));
        DeviceFrame frame = readFrame(channel);
        assertThat(frame.eventTime()).isNull();
        assertThat(frame.latitude()).isNull();
        channel.finishAndReleaseAll();
    }

    @Test
    void queclinkPositionWithoutDeviceTimeIsNotStored() {
        assertThat(TcpTelemetryDecoder.parseQueclink("+RESP:GTFRI,020102,867844003012345,,10,1,1,1.0,43.5,91,15.2,3.3792,6.5244,,0732,0001,ABCD,1234$")).isNull();
    }

    private static DeviceFrame readFrame(EmbeddedChannel channel){
        Object decoded=channel.readInbound();
        if(decoded instanceof TelemetryPacket packet){
            assertThat(packet.frames()).hasSize(1);assertThat(packet.acknowledgement()).isNotEmpty();
            return packet.frames().get(0);
        }
        return (DeviceFrame)decoded;
    }

    private static ByteBuf gt06Frame(int protocol, ByteBuf data) {
        ByteBuf frame = Unpooled.buffer();
        frame.writeByte(0x78);
        frame.writeByte(0x78);
        frame.writeByte(1 + data.readableBytes() + 2 + 2);
        frame.writeByte(protocol);
        frame.writeBytes(data);
        frame.writeShort(1);
        frame.writeShort(ProtocolChecks.x25(frame,2,frame.writerIndex()-2));
        frame.writeByte(0x0D);
        frame.writeByte(0x0A);
        return frame;
    }

    private static org.assertj.core.data.Offset<Double> withinGpsTolerance() {
        return org.assertj.core.data.Offset.offset(0.000001);
    }
}
