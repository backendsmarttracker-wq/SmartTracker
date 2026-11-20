package com.trackpro.telemetry.netty;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.nio.charset.StandardCharsets;

/** Encodes text commands for the tracker's GPRS link: GT06 "online command" (0x80) and Teltonika Codec 12. */
public final class CommandCodec {
    private CommandCodec() { }

    /**
     * GT06 0x80: 78 78 | length | 0x80 | command length (4 + n) | server flag (4) | ASCII command | language 0x0002 |
     * serial (2) | CRC-ITU over length..serial | 0D 0A. The device answers with 0x15 (or 0x21) carrying the same flag.
     */
    public static byte[] gt06(String text, int serverFlag, int serial) {
        byte[] command = text.getBytes(StandardCharsets.US_ASCII);
        ByteBuf packet = Unpooled.buffer(command.length + 16);
        try {
            packet.writeByte(0x78).writeByte(0x78);
            packet.writeByte(1 + 1 + 4 + command.length + 2 + 2 + 2);
            packet.writeByte(0x80);
            packet.writeByte(4 + command.length);
            packet.writeInt(serverFlag);
            packet.writeBytes(command);
            packet.writeShort(0x0002);
            packet.writeShort(serial & 0xFFFF);
            packet.writeShort(ProtocolChecks.x25(packet, 2, packet.writerIndex() - 2));
            packet.writeByte(0x0D).writeByte(0x0A);
            byte[] bytes = new byte[packet.readableBytes()];
            packet.readBytes(bytes);
            return bytes;
        } finally {
            packet.release();
        }
    }

    /**
     * Teltonika Codec 12 command: 00000000 | data size | 0x0C | 1 | type 0x05 | command size | command | 1 |
     * CRC-16/IBM over codec..quantity (4 bytes). The device answers with Codec 12 type 0x06.
     */
    public static byte[] teltonika(String text) {
        byte[] command = text.getBytes(StandardCharsets.US_ASCII);
        int size = command.length + 8;
        ByteBuf packet = Unpooled.buffer(size + 12);
        try {
            packet.writeInt(0);
            packet.writeInt(size);
            int start = packet.writerIndex();
            packet.writeByte(0x0C).writeByte(0x01).writeByte(0x05);
            packet.writeInt(command.length);
            packet.writeBytes(command);
            packet.writeByte(0x01);
            packet.writeInt(ProtocolChecks.ibm(packet, start, size));
            byte[] bytes = new byte[packet.readableBytes()];
            packet.readBytes(bytes);
            return bytes;
        } finally {
            packet.release();
        }
    }
}
