package com.trackpro.telemetry.netty;

import static org.assertj.core.api.Assertions.assertThat;

import com.trackpro.telemetry.DeviceAlarm;
import com.trackpro.telemetry.DeviceFrame;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** GT06 alarm records (0x16/0x26/0x27/0x19) and Teltonika event IO elements decode into typed alarms. */
class TrackerAlarmDecodingTest {

    private static final int SERIAL = 0x0123;

    @ParameterizedTest
    @ValueSource(ints = {0x16, 0x26, 0x27})
    void gpsLbsStatusAlarmRecordsDecodeAndAreAcknowledgedWithTheirOwnProtocolNumber(int protocol) {
        EmbeddedChannel channel = loggedInGt06();
        channel.writeInbound(gt06Frame(protocol, alarmRecord(0x26, 4, 3, 0x01)));

        TelemetryPacket packet = channel.readInbound();
        DeviceFrame frame = packet.frames().get(0);
        assertThat(frame.alarms()).containsExactly(DeviceAlarm.SOS);
        assertThat(frame.latitude()).isCloseTo(6.653563, org.assertj.core.data.Offset.offset(0.00001));
        assertThat(frame.eventTime()).isEqualTo(Instant.parse("2026-11-04T12:30:15Z"));
        assertThat(frame.ignition()).isTrue();
        assertThat(frame.gsmSignal()).isEqualTo(3);
        assertThat(frame.lowInternalBattery()).isFalse();
        // Terminal info 0x26: SOS status bits while charging, so external power is present.
        assertThat(frame.powerCut()).isFalse();
        assertThat(packet.acknowledgement()).containsExactly(expectedAck(protocol));
        // The acknowledgement is held until the record is stored; nothing is written straight away.
        assertThat((Object) channel.readOutbound()).isNull();
        channel.finishAndReleaseAll();
    }

    @Test
    void extendedLbsBlockLengthIsHonoured() {
        EmbeddedChannel channel = loggedInGt06();
        ByteBuf data = gpsBlock();
        data.writeByte(16); data.writeZero(15); // 4G cell block: MCC 2, MNC 1, LAC 4, cell 8.
        data.writeBytes(new byte[]{0x12, 2, 4, 0x02, 0x01});
        channel.writeInbound(gt06Frame(0x27, data));
        DeviceFrame frame = ((TelemetryPacket) channel.readInbound()).frames().get(0);
        assertThat(frame.alarms()).containsExactly(DeviceAlarm.POWER_CUT);
        assertThat(frame.powerCut()).isTrue();
        assertThat(frame.lowInternalBattery()).isTrue();
        channel.finishAndReleaseAll();
    }

    @Test
    void lbsAlarmWithoutPositionIsDecodedAndAcknowledged() {
        EmbeddedChannel channel = loggedInGt06();
        ByteBuf data = Unpooled.buffer();
        data.writeShort(621); data.writeByte(20); data.writeShort(0x1234); data.writeMedium(0x00ABCD);
        data.writeBytes(new byte[]{0x02, 5, 4, 0x13, 0x02});
        channel.writeInbound(gt06Frame(0x19, data));
        TelemetryPacket packet = channel.readInbound();
        DeviceFrame frame = packet.frames().get(0);
        assertThat(frame.alarms()).containsExactly(DeviceAlarm.TAMPER);
        assertThat(frame.latitude()).isNull();
        assertThat(frame.eventTime()).isNull();
        assertThat(packet.acknowledgement()).containsExactly(expectedAck(0x19));
        channel.finishAndReleaseAll();
    }

    @Test
    void alarmByteMapping() {
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x01)).isEqualTo(DeviceAlarm.SOS);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x02)).isEqualTo(DeviceAlarm.POWER_CUT);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x03)).isEqualTo(DeviceAlarm.SHOCK);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x04)).isEqualTo(DeviceAlarm.GEOFENCE_ENTER);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x05)).isEqualTo(DeviceAlarm.GEOFENCE_EXIT);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x06)).isEqualTo(DeviceAlarm.OVERSPEED);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x09)).as("towing only on some models").isEqualTo(DeviceAlarm.SHOCK);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x0E)).isEqualTo(DeviceAlarm.LOW_BATTERY);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x0F)).isEqualTo(DeviceAlarm.LOW_BATTERY);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x11)).isEqualTo(DeviceAlarm.POWER_OFF);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x13)).isEqualTo(DeviceAlarm.TAMPER);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x14)).isEqualTo(DeviceAlarm.DOOR);
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x00)).isNull();
        assertThat(TcpTelemetryDecoder.gt06Alarm(0x7F)).isNull();
    }

    @Test
    void terminalInfoPowerAndBatteryLevels() {
        assertThat(TcpTelemetryDecoder.gt06PowerCut(0x12, 0)).isTrue();
        assertThat(TcpTelemetryDecoder.gt06PowerCut(0x02, 0)).isFalse();
        assertThat(TcpTelemetryDecoder.gt06PowerCut(0x1A, 0)).as("low-battery status, not charging: power unknown").isNull();
        assertThat(TcpTelemetryDecoder.gt06PowerCut(0x1E, 0)).as("charging means external power").isFalse();
        assertThat(TcpTelemetryDecoder.gt06LowBattery(0x02, 2, 0)).isTrue();
        assertThat(TcpTelemetryDecoder.gt06LowBattery(0x02, 1, 0)).isTrue();
        assertThat(TcpTelemetryDecoder.gt06LowBattery(0x02, 4, 0)).isFalse();
        assertThat(TcpTelemetryDecoder.gt06LowBattery(0x02, 0, 0)).as("level 0 is not filled by every firmware").isNull();
        assertThat(TcpTelemetryDecoder.gt06LowBattery(0x1A, 6, 0)).as("low-battery terminal status").isTrue();
        assertThat(TcpTelemetryDecoder.gt06LowBattery(0x02, 5, 0x0E)).isTrue();
    }

    @Test
    void heartbeatVoltageLevelReportsLowInternalBattery() {
        EmbeddedChannel channel = loggedInGt06();
        channel.writeInbound(gt06Frame(0x13, Unpooled.wrappedBuffer(new byte[]{0x02, 2, 4, 0, 2})));
        DeviceFrame frame = ((TelemetryPacket) channel.readInbound()).frames().get(0);
        assertThat(frame.lowInternalBattery()).isTrue();
        assertThat(frame.alarm()).isNull();
        assertThat(frame.voltageMv()).isNull();
        channel.finishAndReleaseAll();
    }

    @Test
    void teltonikaEventIoElementsBecomeAlarmsOnlyWhenTheyTriggeredTheRecord() {
        DeviceFrame towing = teltonikaRecord(246, new long[][]{{246, 1}, {252, 0}}, new long[][]{{67, 3900}, {66, 12600}});
        assertThat(towing.alarms()).containsExactly(DeviceAlarm.TOWING);
        assertThat(towing.powerCut()).isFalse();
        assertThat(towing.lowInternalBattery()).isFalse();
        assertThat(towing.voltageMv()).isEqualTo(12600);

        DeviceFrame periodic = teltonikaRecord(0, new long[][]{{246, 1}, {247, 1}, {249, 1}}, new long[][]{{67, 3300}});
        assertThat(periodic.alarm()).as("status values in a periodic record are not events").isNull();
        assertThat(periodic.lowInternalBattery()).isTrue();

        assertThat(teltonikaRecord(247, new long[][]{{247, 1}}, new long[0][]).alarms()).containsExactly(DeviceAlarm.CRASH);
        assertThat(teltonikaRecord(249, new long[][]{{249, 1}}, new long[0][]).alarms()).containsExactly(DeviceAlarm.JAMMING);
        assertThat(teltonikaRecord(249, new long[][]{{249, 0}}, new long[0][]).alarm()).as("jamming stop").isNull();
        assertThat(teltonikaRecord(236, new long[][]{{236, 1}}, new long[0][]).alarms()).containsExactly(DeviceAlarm.SOS);
        DeviceFrame unplugged = teltonikaRecord(252, new long[][]{{252, 1}}, new long[0][]);
        assertThat(unplugged.powerCut()).isTrue();
        assertThat(unplugged.alarms()).containsExactly(DeviceAlarm.POWER_CUT);
        assertThat(TcpTelemetryDecoder.teltonikaLowBattery(3600)).as("between thresholds").isNull();
    }

    private static DeviceFrame teltonikaRecord(int eventIoId, long[][] oneByte, long[][] twoByte) {
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());
        ByteBuf login = Unpooled.buffer();
        login.writeShort(15);
        login.writeCharSequence("356307042441013", StandardCharsets.US_ASCII);
        channel.writeInbound(login);
        io.netty.util.ReferenceCountUtil.release(channel.readOutbound());

        ByteBuf avl = Unpooled.buffer();
        avl.writeByte(0x08).writeByte(1);
        avl.writeLong(Instant.parse("2026-11-04T12:30:15Z").toEpochMilli());
        avl.writeByte(0).writeInt(33792000).writeInt(65244000).writeShort(42).writeShort(180).writeByte(9).writeShort(20);
        avl.writeByte(eventIoId);
        avl.writeByte(oneByte.length + twoByte.length);
        avl.writeByte(oneByte.length);
        for (long[] io : oneByte) avl.writeByte((int) io[0]).writeByte((int) io[1]);
        avl.writeByte(twoByte.length);
        for (long[] io : twoByte) avl.writeByte((int) io[0]).writeShort((int) io[1]);
        avl.writeByte(0).writeByte(0);
        avl.writeByte(1);
        ByteBuf packet = Unpooled.buffer();
        packet.writeInt(0).writeInt(avl.readableBytes()).writeBytes(avl.copy());
        packet.writeInt(ProtocolChecks.ibm(avl, avl.readerIndex(), avl.readableBytes()));
        channel.writeInbound(packet);
        TelemetryPacket decoded = channel.readInbound();
        channel.finishAndReleaseAll();
        return decoded.frames().get(0);
    }

    private static EmbeddedChannel loggedInGt06() {
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());
        channel.writeInbound(gt06Frame(0x01, Unpooled.wrappedBuffer(new byte[]{0x03, 0x57, 0x44, 0x51, 0x01, 0x46, 0x76, 0x41})));
        io.netty.util.ReferenceCountUtil.release(channel.readOutbound());
        return channel;
    }

    private static ByteBuf gpsBlock() {
        ByteBuf data = Unpooled.buffer();
        data.writeBytes(new byte[]{26, 11, 4, 12, 30, 15});
        data.writeByte(0xC9);
        data.writeInt((int) Math.round(6.653563 * 1_800_000));
        data.writeInt((int) Math.round(3.337887 * 1_800_000));
        data.writeByte(0);
        data.writeShort(0x1400);
        return data;
    }

    private static ByteBuf alarmRecord(int terminalInfo, int voltageLevel, int gsm, int alarm) {
        ByteBuf data = gpsBlock();
        data.writeByte(9); data.writeShort(621); data.writeByte(20); data.writeShort(0x1234); data.writeMedium(0x00ABCD);
        data.writeBytes(new byte[]{(byte) terminalInfo, (byte) voltageLevel, (byte) gsm, (byte) alarm, 0x02});
        return data;
    }

    private static byte[] expectedAck(int protocol) {
        ByteBuf body = Unpooled.wrappedBuffer(new byte[]{0x05, (byte) protocol, (byte) (SERIAL >> 8), (byte) SERIAL});
        int crc = ProtocolChecks.x25(body, 0, 4);
        return new byte[]{0x78, 0x78, 0x05, (byte) protocol, (byte) (SERIAL >> 8), (byte) SERIAL, (byte) (crc >> 8), (byte) crc, 0x0D, 0x0A};
    }

    private static ByteBuf gt06Frame(int protocol, ByteBuf data) {
        ByteBuf frame = Unpooled.buffer();
        frame.writeByte(0x78).writeByte(0x78);
        frame.writeByte(1 + data.readableBytes() + 2 + 2);
        frame.writeByte(protocol);
        frame.writeBytes(data);
        frame.writeShort(SERIAL);
        frame.writeShort(ProtocolChecks.x25(frame, 2, frame.writerIndex() - 2));
        frame.writeByte(0x0D).writeByte(0x0A);
        return frame;
    }
}
