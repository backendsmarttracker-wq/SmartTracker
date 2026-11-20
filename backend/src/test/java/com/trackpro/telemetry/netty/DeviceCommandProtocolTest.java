package com.trackpro.telemetry.netty;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** GPRS commands: encoded packets carry valid checksums, logins register the connection, replies are decoded. */
class DeviceCommandProtocolTest {
    private final List<String> replies = new ArrayList<>();

    @AfterEach void reset() { DeviceSessions.onReply(null); }

    /** A GT06 frame (78 78 | len | protocol | content | serial | CRC-ITU | 0D 0A) as a tracker would send it. */
    static byte[] gt06Frame(int protocol, byte[] content, int serial) {
        ByteBuf frame = Unpooled.buffer();
        frame.writeByte(0x78).writeByte(0x78).writeByte(1 + content.length + 2 + 2).writeByte(protocol)
                .writeBytes(content).writeShort(serial);
        frame.writeShort(ProtocolChecks.x25(frame, 2, frame.writerIndex() - 2)).writeByte(0x0D).writeByte(0x0A);
        byte[] bytes = new byte[frame.readableBytes()];
        frame.readBytes(bytes);
        return bytes;
    }

    static byte[] bcdImei(String imei) {
        String padded = "0" + imei;
        byte[] out = new byte[8];
        for (int i = 0; i < 8; i++) out[i] = (byte) Integer.parseInt(padded.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    @Test void gt06CommandPacketIsWellFormed() {
        byte[] packet = CommandCodec.gt06("WHERE#", 0x01020304, 7);
        ByteBuf buf = Unpooled.wrappedBuffer(packet);
        assertEquals(0x78, buf.getUnsignedByte(0));
        assertEquals(0x78, buf.getUnsignedByte(1));
        int length = buf.getUnsignedByte(2);
        assertEquals(packet.length - 5, length, "length counts protocol..CRC");
        assertEquals(0x80, buf.getUnsignedByte(3));
        assertEquals(4 + 6, buf.getUnsignedByte(4));
        assertEquals(0x01020304, buf.getInt(5));
        assertEquals("WHERE#", buf.toString(9, 6, StandardCharsets.US_ASCII));
        assertEquals(7, buf.getUnsignedShort(packet.length - 6));
        assertEquals(ProtocolChecks.x25(buf, 2, length - 1), buf.getUnsignedShort(packet.length - 4));
        assertEquals(0x0D, buf.getUnsignedByte(packet.length - 2));
        assertEquals(0x0A, buf.getUnsignedByte(packet.length - 1));
    }

    @Test void teltonikaCodec12PacketIsWellFormed() {
        byte[] packet = CommandCodec.teltonika("getgps");
        ByteBuf buf = Unpooled.wrappedBuffer(packet);
        assertEquals(0, buf.getInt(0));
        int size = buf.getInt(4);
        assertEquals(6 + 8, size);
        assertEquals(0x0C, buf.getUnsignedByte(8));
        assertEquals(0x05, buf.getUnsignedByte(10));
        assertEquals(6, buf.getInt(11));
        assertEquals("getgps", buf.toString(15, 6, StandardCharsets.US_ASCII));
        assertEquals(ProtocolChecks.ibm(buf, 8, size), buf.getInt(8 + size));
    }

    @Test void gt06LoginRegistersTheConnectionAndCommandRepliesAreDecoded() {
        DeviceSessions.onReply((imei, reply) -> replies.add(imei + "|" + reply.serverFlag() + "|" + reply.text()));
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());
        String imei = "357445100951074";
        channel.writeInbound(Unpooled.wrappedBuffer(gt06Frame(0x01, bcdImei(imei), 1)));
        assertEquals(DeviceSessions.Protocol.GT06, DeviceSessions.online(imei).orElseThrow());
        assertTrue(DeviceSessions.send(imei, CommandCodec.gt06("WHERE#", 42, 2)));
        Object written = channel.readOutbound();
        while (written instanceof ByteBuf ack && ack.getUnsignedByte(3) == 0x01) { ack.release(); written = channel.readOutbound(); }
        assertNotNull(written, "the command reached the socket");

        byte[] text = "Lat:N6.454182,Lon:E3.507150".getBytes(StandardCharsets.US_ASCII);
        ByteBuf content = Unpooled.buffer();
        content.writeByte(4 + text.length).writeInt(42).writeBytes(text).writeShort(0x0002);
        byte[] reply = new byte[content.readableBytes()];
        content.readBytes(reply);
        channel.writeInbound(Unpooled.wrappedBuffer(gt06Frame(0x15, reply, 3)));
        assertEquals(List.of(imei + "|42|Lat:N6.454182,Lon:E3.507150"), replies);

        channel.close();
        assertTrue(DeviceSessions.online(imei).isEmpty(), "closing the socket drops the session");
    }

    @Test void teltonikaLoginRegistersAndCodec12RepliesAreDecoded() {
        DeviceSessions.onReply((imei, reply) -> replies.add(imei + "|" + reply.serverFlag() + "|" + reply.text()));
        EmbeddedChannel channel = new EmbeddedChannel(new TcpTelemetryDecoder());
        String imei = "352093081234567";
        ByteBuf login = Unpooled.buffer().writeShort(imei.length()).writeBytes(imei.getBytes(StandardCharsets.US_ASCII));
        channel.writeInbound(login);
        assertEquals(DeviceSessions.Protocol.TELTONIKA, DeviceSessions.online(imei).orElseThrow());

        byte[] text = "GPS:1 Sat:9 Lat:6.4 Long:3.5".getBytes(StandardCharsets.US_ASCII);
        int size = text.length + 8;
        ByteBuf response = Unpooled.buffer();
        response.writeInt(0).writeInt(size);
        int start = response.writerIndex();
        response.writeByte(0x0C).writeByte(1).writeByte(0x06).writeInt(text.length).writeBytes(text).writeByte(1);
        response.writeInt(ProtocolChecks.ibm(response, start, size));
        channel.writeInbound(response);
        assertEquals(List.of(imei + "|null|GPS:1 Sat:9 Lat:6.4 Long:3.5"), replies);
        channel.close();
    }
}
