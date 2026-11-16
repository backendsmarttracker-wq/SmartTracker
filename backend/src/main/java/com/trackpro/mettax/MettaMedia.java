package com.trackpro.mettax;

import static com.trackpro.mettax.MettaCodec.*;

import java.nio.ByteBuffer;

/** JT1078 extended RTP framing specified by MettaX. Audio uses G.711 A-law (8 kHz, mono). */
public final class MettaMedia {
  public record Packet(
      String terminal,
      int channel,
      int payloadType,
      int dataType,
      int fragment,
      int sequence,
      long timestamp,
      byte[] body) {}

  private MettaMedia() {}

  public static int length(byte[] header) {
    if (header.length < 16) return -1;
    ByteBuffer b = ByteBuffer.wrap(header);
    if (b.getInt() != 0x30316364 || (header[4] & 0xff) != 0x81)
      throw new IllegalArgumentException("Invalid media header");
    int type = (header[15] & 255) >>> 4;
    if ((header[15] & 15) > 3)
      throw new IllegalArgumentException("Invalid media fragmentation flag");
    if (type > 4) throw new IllegalArgumentException("Unsupported media packet type");
    int offset = type <= 2 ? 28 : type == 3 ? 24 : 16;
    if (header.length < offset + 2) return -1;
    int n = Short.toUnsignedInt(b.getShort(offset));
    if (n > 950) throw new IllegalArgumentException("Media payload exceeds 950 bytes");
    return offset + 2 + n;
  }

  public static Packet decode(byte[] wire) {
    if (length(wire) != wire.length) throw new IllegalArgumentException("Invalid media length");
    Reader r = new Reader(wire);
    r.u32();
    r.u8();
    int pt = r.u8() & 127, seq = r.u16();
    String terminal = digits(r.bytes(6));
    int channel = r.u8(), types = r.u8(), type = types >>> 4;
    long timestamp = type == 4 ? 0 : r.u64();
    if (type <= 2) {
      r.u16();
      r.u16();
    }
    return new Packet(terminal, channel, pt, type, types & 15, seq, timestamp, r.bytes(r.u16()));
  }

  public static byte[] audio(
      String terminal, int channel, int sequence, long timestamp, byte[] pcm16le) {
    if (pcm16le.length == 0 || (pcm16le.length & 1) != 0 || pcm16le.length > 1900)
      throw new IllegalArgumentException("Audio packet requires 1–950 PCM samples");
    byte[] audio = new byte[pcm16le.length / 2];
    for (int i = 0; i < audio.length; i++) {
      short sample = (short) ((pcm16le[i * 2] & 255) | (pcm16le[i * 2 + 1] << 8));
      audio[i] = alaw(sample);
    }
    return new Writer()
        .u32(0x30316364)
        .u8(0x81)
        .u8(0x86)
        .u16(sequence & 65535)
        .bytes(bcdDigits(terminal, 6))
        .u8(channel)
        .u8(0x30)
        .u64(timestamp)
        .u16(audio.length)
        .bytes(audio)
        .array();
  }

  public static byte alaw(short input) {
    int pcm = input;
    int mask = pcm >= 0 ? 0xd5 : 0x55;
    if (pcm < 0) pcm = -pcm - 1;
    pcm = Math.min(pcm, 32767);
    int segment = 0;
    for (int threshold = 255; segment < 7 && pcm > threshold; threshold = (threshold << 1) | 1)
      segment++;
    int value = segment << 4;
    value |= segment == 0 ? (pcm >> 4) & 15 : (pcm >> (segment + 3)) & 15;
    return (byte) (value ^ mask);
  }
}
