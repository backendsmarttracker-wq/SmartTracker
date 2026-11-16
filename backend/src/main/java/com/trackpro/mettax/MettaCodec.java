package com.trackpro.mettax;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * MettaX 1.9.0.1 framing. Extended JT808 headers are accepted without changing the documented
 * legacy layout.
 */
public final class MettaCodec {
  public static final Charset GBK = Charset.forName("GBK");

  public record Message(
      int id, String terminal, int sequence, int version, int total, int part, byte[] body) {}

  private MettaCodec() {}

  public static byte[] encode(Message message) {
    if (message.body().length > 1023)
      throw new IllegalArgumentException("A frame body cannot exceed 1023 bytes");
    Writer data =
        new Writer()
            .u16(message.id())
            .u16(
                message.body().length
                    | (message.version() >= 0 ? 0x4000 : 0)
                    | (message.total() > 1 ? 0x2000 : 0));
    if (message.version() >= 0) data.u8(message.version());
    data.bytes(bcdDigits(message.terminal(), message.version() >= 0 ? 10 : 6))
        .u16(message.sequence());
    if (message.total() > 1) data.u16(message.total()).u16(message.part());
    data.bytes(message.body());
    byte[] plain = data.array();
    int checksum = 0;
    for (byte b : plain) checksum ^= b & 255;
    ByteArrayOutputStream result = new ByteArrayOutputStream();
    result.write(0x7e);
    for (byte b : new Writer().bytes(plain).u8(checksum).array()) {
      if ((b & 255) == 0x7e) {
        result.write(0x7d);
        result.write(2);
      } else if ((b & 255) == 0x7d) {
        result.write(0x7d);
        result.write(1);
      } else result.write(b);
    }
    result.write(0x7e);
    return result.toByteArray();
  }

  public static Message decode(byte[] wire) {
    if (wire.length < 15 || wire[0] != 0x7e || wire[wire.length - 1] != 0x7e)
      throw new IllegalArgumentException("Invalid delimiters");
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (int i = 1; i < wire.length - 1; i++) {
      int b = wire[i] & 255;
      if (b == 0x7d) {
        if (++i >= wire.length - 1 || (wire[i] != 1 && wire[i] != 2))
          throw new IllegalArgumentException("Invalid escape");
        b = wire[i] == 1 ? 0x7d : 0x7e;
      } else if (b == 0x7e) throw new IllegalArgumentException("Unescaped delimiter");
      out.write(b);
    }
    byte[] plain = out.toByteArray();
    int xor = 0;
    for (byte b : plain) xor ^= b & 255;
    if (xor != 0) throw new IllegalArgumentException("Invalid checksum");
    Reader in = new Reader(Arrays.copyOf(plain, plain.length - 1));
    int id = in.u16(), flags = in.u16();
    if ((flags & 0x1c00) != 0)
      throw new IllegalArgumentException("Encrypted frames require negotiated keys");
    int version = (flags & 0x4000) != 0 ? in.u8() : -1;
    String terminal = digits(in.bytes(version >= 0 ? 10 : 6));
    int sequence = in.u16();
    int total = 1, part = 1;
    if ((flags & 0x2000) != 0) {
      total = in.u16();
      part = in.u16();
    }
    if (total < 1 || total > 4096 || part < 1 || part > total || in.remaining() != (flags & 1023))
      throw new IllegalArgumentException("Invalid frame size or packet index");
    return new Message(id, terminal, sequence, version, total, part, in.bytes(in.remaining()));
  }

  public static byte[] bcdDigits(String value, int bytes) {
    if (value == null || !value.matches("[0-9]{1," + bytes * 2 + "}"))
      throw new IllegalArgumentException("Invalid terminal/time digits");
    return HexFormat.of().parseHex("0".repeat(bytes * 2 - value.length()) + value);
  }

  public static String digits(byte[] data) {
    String text = HexFormat.of().formatHex(data);
    if (!text.matches("[0-9]+")) throw new IllegalArgumentException("Invalid BCD");
    return text;
  }

  public static byte[] time(String value) {
    if (value == null || value.isBlank()) return new byte[6];
    LocalDateTime parsed = LocalDateTime.parse(value);
    if (parsed.getYear() < 2000 || parsed.getYear() > 2099)
      throw new IllegalArgumentException("Time must be between 2000 and 2099");
    return bcdDigits(parsed.format(DateTimeFormatter.ofPattern("yyMMddHHmmss")), 6);
  }

  public static String time(byte[] bytes) {
    if (Arrays.equals(bytes, new byte[6])) return "";
    String d = digits(bytes);
    return LocalDateTime.parse(
            "20" + d,
            DateTimeFormatter.ofPattern("uuuuMMddHHmmss")
                .withResolverStyle(java.time.format.ResolverStyle.STRICT))
        .toString();
  }

  public static final class Writer {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    public Writer u8(long n) {
      if (n < 0 || n > 255) throw new IllegalArgumentException("BYTE out of range");
      out.write((int) n);
      return this;
    }

    public Writer u16(long n) {
      if (n < 0 || n > 65535) throw new IllegalArgumentException("WORD out of range");
      return u8(n >>> 8).u8(n & 255);
    }

    public Writer u32(long n) {
      if (n < 0 || n > 0xffffffffL) throw new IllegalArgumentException("DWORD out of range");
      return u16(n >>> 16).u16(n & 65535);
    }

    public Writer u64(long n) {
      return bytes(ByteBuffer.allocate(8).putLong(n).array());
    }

    public Writer bytes(byte[] b) {
      out.writeBytes(b);
      return this;
    }

    public Writer text(String s) {
      return bytes(s.getBytes(GBK));
    }

    public Writer string8(String s) {
      byte[] b = s.getBytes(GBK);
      return u8(b.length).bytes(b);
    }

    public byte[] array() {
      return out.toByteArray();
    }
  }

  public static final class Reader {
    private final ByteBuffer data;

    public Reader(byte[] bytes) {
      data = ByteBuffer.wrap(bytes);
    }

    public int remaining() {
      return data.remaining();
    }

    public int u8() {
      need(1);
      return data.get() & 255;
    }

    public int u16() {
      need(2);
      return data.getShort() & 65535;
    }

    public long u32() {
      need(4);
      return Integer.toUnsignedLong(data.getInt());
    }

    public long u64() {
      need(8);
      return data.getLong();
    }

    public byte[] bytes(int length) {
      need(length);
      byte[] b = new byte[length];
      data.get(b);
      return b;
    }

    public String text(int n) {
      return new String(bytes(n), GBK);
    }

    public String string8() {
      return text(u8());
    }

    private void need(int n) {
      if (n < 0 || data.remaining() < n)
        throw new IllegalArgumentException("Truncated MettaX message");
    }
  }
}
