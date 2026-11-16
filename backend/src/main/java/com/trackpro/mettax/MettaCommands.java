package com.trackpro.mettax;

import static com.trackpro.mettax.MettaCodec.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.HexFormat;

/** Structured command bodies; field widths follow the vendor's 1.9.0.1 tables. */
public final class MettaCommands {
  public record Field(String name, String type, String hint, String defaultValue) {}

  public record Capability(String key, String label, int messageId, List<Field> fields) {}

  public record Encoded(int messageId, byte[] body) {}

  private static Field f(String name, String type, String hint, String value) {
    return new Field(name, type, hint, value);
  }

  private static final Field CHANNEL =
      f(
          "channel",
          "number",
          "Logical camera channel (1 road, 2 cabin; 0 all where supported)",
          "1");
  private static final Field START =
      f("startTime", "datetime-local", "Camera local time; blank means no lower bound", "");
  private static final Field END =
      f("endTime", "datetime-local", "Camera local time; blank means no upper bound", "");
  private static final Field HOST =
      f("host", "text", "Public media/attachment/FTP host; no scheme", "");
  private static final Field TCP = f("tcpPort", "number", "TCP listening port", "5263");
  private static final Field UDP =
      f("udpPort", "number", "UDP listening port; 0 disables UDP", "0");
  private static final Field MEDIA =
      f("mediaType", "number", "0 audio/video, 1 audio, 2 video, 3 either", "0");
  private static final Field STREAM =
      f("streamType", "number", "Recording: 0 all, 1 main, 2 sub; live: 0 main, 1 sub", "0");
  private static final Field STORAGE = f("storageType", "number", "0 all, 1 main, 2 backup", "0");
  private static final Field ALERT =
      f("alarmMask", "text", "Unsigned 64-bit hexadecimal alarm mask", "0000000000000000");
  private static final Field SERIAL =
      f("responseSequence", "number", "Sequence of the original request/report", "0");
  public static final List<Capability> CATALOG =
      List.of(
          new Capability(
              "confirmAlert",
              "Confirm device alert",
              0x8203,
              List.of(
                  SERIAL, f("alarmMask", "text", "32-bit manual confirmation mask", "00000001"))),
          new Capability(
              "relay",
              "Relay control",
              0x8105,
              List.of(f("command", "number", "112 relay off; 113 relay on", "113"))),
          new Capability(
              "text",
              "Text / text-to-speech",
              0x8300,
              List.of(
                  f("flags", "number", "Bit 0 urgent, 2 screen, 3 speech, 4 advertising", "8"),
                  f("text", "text", "GBK text (maximum 1024 bytes)", ""))),
          new Capability(
              "transparent",
              "Peripheral / serial passthrough",
              0x8900,
              List.of(
                  f(
                      "type",
                      "number",
                      "0 GNSS, 11 permit IC, 65 serial 1, 66 serial 2, 247 status, 248 information,"
                          + " 240–255 custom",
                      "247"),
                  f("dataHex", "text", "Peripheral payload, hexadecimal bytes", ""))),
          new Capability(
              "capture",
              "Capture photos / start recording",
              0x8801,
              List.of(
                  CHANNEL,
                  f("captureCommand", "number", "0 stop, 65535 video, otherwise photo count", "1"),
                  f("interval", "number", "Seconds; 0 continuous/minimum interval", "0"),
                  f("save", "number", "0 upload, 1 save locally", "0"),
                  f("resolution", "number", "1–8 documented resolution presets", "4"),
                  f("quality", "number", "1 best quality to 10 highest compression", "5"),
                  f("brightness", "number", "0–255", "128"),
                  f("contrast", "number", "0–127", "64"),
                  f("saturation", "number", "0–127", "64"),
                  f("chroma", "number", "0–255", "128"))),
          new Capability(
              "live",
              "Start video / intercom / listening / broadcast",
              0x9101,
              List.of(
                  HOST,
                  TCP,
                  UDP,
                  CHANNEL,
                  f(
                      "mediaType",
                      "number",
                      "0 audio/video, 1 video, 2 intercom, 3 listening, 4 broadcast, 5 passthrough",
                      "0"),
                  STREAM)),
          new Capability(
              "liveControl",
              "Control live video / audio",
              0x9102,
              List.of(
                  CHANNEL,
                  f(
                      "control",
                      "number",
                      "0 close, 1 switch, 2 pause, 3 resume, 4 close intercom",
                      "0"),
                  f("closeType", "number", "0 both, 1 audio, 2 video, 3 open both", "0"),
                  STREAM)),
          new Capability(
              "recordings",
              "Find camera recordings",
              0x9205,
              List.of(CHANNEL, START, END, ALERT, MEDIA, STREAM, STORAGE)),
          new Capability(
              "playback",
              "Start camera recording playback",
              0x9201,
              List.of(
                  HOST,
                  TCP,
                  UDP,
                  CHANNEL,
                  MEDIA,
                  STREAM,
                  STORAGE,
                  f(
                      "mode",
                      "number",
                      "0 normal, 1 fast forward, 2 rewind keyframes, 3 keyframes, 4 single frame",
                      "0"),
                  f("speed", "number", "0 unused, 1 1x, 2 2x, 3 4x, 4 8x, 5 16x", "0"),
                  START,
                  END)),
          new Capability(
              "playbackControl",
              "Control recording playback",
              0x9202,
              List.of(
                  CHANNEL,
                  f(
                      "control",
                      "number",
                      "0 start, 1 pause, 2 end, 3 fast forward, 4 rewind, 5 seek, 6 keyframes",
                      "0"),
                  f("speed", "number", "0 unused, 1–5: 1x/2x/4x/8x/16x", "0"),
                  f("seekTime", "datetime-local", "Seek target in camera local time", ""))),
          new Capability(
              "upload",
              "Upload recordings to FTP",
              0x9206,
              List.of(
                  HOST,
                  f("tcpPort", "number", "FTP port", "21"),
                  f("username", "text", "FTP username", ""),
                  f("password", "password", "FTP password (not saved in command history)", ""),
                  f("path", "text", "FTP destination path", "/"),
                  CHANNEL,
                  START,
                  END,
                  ALERT,
                  MEDIA,
                  STREAM,
                  STORAGE,
                  f("conditions", "number", "Bit 0 WiFi, 1 LAN, 2 mobile data", "7"))),
          new Capability(
              "uploadControl",
              "Pause / resume / cancel file transfer",
              0x9207,
              List.of(SERIAL, f("control", "number", "0 pause, 1 resume, 2 cancel", "0"))),
          new Capability(
              "attachments",
              "Request alert attachments",
              0x9208,
              List.of(
                  HOST,
                  f("tcpPort", "number", "Attachment receiver TCP port", "5017"),
                  UDP,
                  f("identifierHex", "text", "16-byte alert identifier from the event", ""),
                  f(
                      "alertNumber",
                      "text",
                      "Leave blank to assign a unique platform alert reference",
                      ""))));

  private MettaCommands() {}

  public static Encoded encode(String key, JsonNode args) {
    Capability c =
        CATALOG.stream()
            .filter(v -> v.key().equals(key))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown MettaX command"));
    if (args == null || !args.isObject())
      throw new IllegalArgumentException("Command arguments must be an object");
    Set<String> allowed = new HashSet<>();
    c.fields().forEach(v -> allowed.add(v.name()));
    args.fieldNames()
        .forEachRemaining(
            k -> {
              if (!allowed.contains(k)) throw new IllegalArgumentException("Unknown field: " + k);
            });
    Params p = new Params(c, args);
    Writer w = new Writer();
    switch (key) {
      case "confirmAlert" -> w.u16(p.n("responseSequence", 0, 65535)).u32(p.mask("alarmMask", 4));
      case "relay" -> w.u8(p.n("command", 112, 113));
      case "text" -> {
        long flags = p.n("flags", 0, 61);
        if ((flags & 2) != 0) throw new IllegalArgumentException("Text flag bit 1 is reserved");
        if (!GBK.newEncoder().canEncode(p.s("text")))
          throw new IllegalArgumentException(
              "The camera accepts GBK text; remove unsupported characters such as emoji");
        byte[] b = p.s("text").getBytes(GBK);
        if (b.length == 0 || b.length > 1024)
          throw new IllegalArgumentException("Text requires 1–1024 GBK bytes");
        w.u8(flags).bytes(b);
      }
      case "transparent" -> {
        int t = (int) p.n("type", 0, 255);
        if (t != 0 && t != 11 && t != 65 && t != 66 && t < 240)
          throw new IllegalArgumentException("Reserved passthrough type");
        w.u8(t).bytes(p.hex("dataHex", -1));
      }
      case "capture" -> {
        long channel = p.n("channel", 0, 101);
        if (channel > 37 && channel != 100 && channel != 101)
          throw new IllegalArgumentException("Reserved capture channel");
        w.u8(channel)
            .u16(p.n("captureCommand", 0, 65535))
            .u16(p.n("interval", 0, 65535))
            .u8(p.n("save", 0, 1))
            .u8(p.n("resolution", 1, 8))
            .u8(p.n("quality", 1, 10))
            .u8(p.n("brightness", 0, 255))
            .u8(p.n("contrast", 0, 127))
            .u8(p.n("saturation", 0, 127))
            .u8(p.n("chroma", 0, 255));
      }
      case "live" -> {
        server(w, p);
        w.u8(p.n("channel", 1, 37)).u8(p.n("mediaType", 0, 5)).u8(p.n("streamType", 0, 1));
      }
      case "liveControl" ->
          w.u8(p.n("channel", 1, 37))
              .u8(p.n("control", 0, 4))
              .u8(p.n("closeType", 0, 3))
              .u8(p.n("streamType", 0, 1));
      case "recordings" -> {
        w.u8(p.n("channel", 0, 37));
        range(w, p);
        filters(w, p);
      }
      case "playback" -> {
        long mode = p.n("mode", 0, 4), speed = p.n("speed", 0, 5);
        if ((mode == 1 || mode == 2) && speed == 0)
          throw new IllegalArgumentException("Choose a playback speed for fast forward or rewind");
        server(w, p);
        w.u8(p.n("channel", 1, 37))
            .u8(p.n("mediaType", 0, 3))
            .u8(p.n("streamType", 0, 2))
            .u8(p.n("storageType", 0, 2))
            .u8(mode)
            .u8(mode == 1 || mode == 2 ? speed : 0);
        range(w, p);
      }
      case "playbackControl" -> {
        long control = p.n("control", 0, 6);
        if ((control == 3 || control == 4) && p.n("speed", 0, 5) == 0)
          throw new IllegalArgumentException("Choose a playback speed for fast forward or rewind");
        if (control == 5 && p.s("seekTime").isBlank())
          throw new IllegalArgumentException("Seek time is required");
        w.u8(p.n("channel", 1, 37)).u8(control).u8(p.n("speed", 0, 5)).bytes(time(p.s("seekTime")));
      }
      case "upload" -> {
        host(p.s("host"));
        w.string8(p.s("host"))
            .u16(p.n("tcpPort", 1, 65535))
            .string8(p.s("username"))
            .string8(p.s("password"))
            .string8(p.s("path"))
            .u8(p.n("channel", 0, 37));
        range(w, p);
        filters(w, p);
        w.u8(p.n("conditions", 0, 7));
      }
      case "uploadControl" -> w.u16(p.n("responseSequence", 0, 65535)).u8(p.n("control", 0, 2));
      case "attachments" -> {
        server(w, p);
        w.bytes(p.hex("identifierHex", 16));
        byte[] number = p.s("alertNumber").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        if (number.length < 1
            || number.length > 32
            || !p.s("alertNumber").matches("[A-Za-z0-9_-]+"))
          throw new IllegalArgumentException("Invalid alert number");
        w.bytes(Arrays.copyOf(number, 32)).bytes(new byte[16]);
      }
      default -> throw new IllegalArgumentException("Unsupported command");
    }
    if (w.array().length > 4096) throw new IllegalArgumentException("Command too large");
    return new Encoded(c.messageId(), w.array());
  }

  private static void server(Writer w, Params p) {
    host(p.s("host"));
    long tcp = p.n("tcpPort", 0, 65535), udp = p.n("udpPort", 0, 65535);
    if (tcp == 0 && udp == 0) throw new IllegalArgumentException("A TCP or UDP port is required");
    w.string8(p.s("host")).u16(tcp).u16(udp);
  }

  private static void host(String s) {
    if (s.isBlank() || s.length() > 253 || !s.matches("[A-Za-z0-9.:-]+"))
      throw new IllegalArgumentException("Invalid destination host");
  }

  private static void range(Writer w, Params p) {
    String a = p.s("startTime"), b = p.s("endTime");
    if (!a.isBlank()
        && !b.isBlank()
        && java.time.LocalDateTime.parse(a).isAfter(java.time.LocalDateTime.parse(b)))
      throw new IllegalArgumentException("End time precedes start time");
    w.bytes(time(a)).bytes(time(b));
  }

  private static void filters(Writer w, Params p) {
    w.u64(p.mask("alarmMask", 8))
        .u8(p.n("mediaType", 0, 3))
        .u8(p.n("streamType", 0, 2))
        .u8(p.n("storageType", 0, 2));
  }

  private record Params(Capability capability, JsonNode node) {
    String s(String key) {
      JsonNode v = node.get(key);
      return v != null && !v.isNull()
          ? v.asText()
          : capability.fields().stream()
              .filter(f -> f.name().equals(key))
              .findFirst()
              .orElseThrow()
              .defaultValue();
    }

    long n(String key, long min, long max) {
      try {
        long n = Long.parseLong(s(key));
        if (n < min || n > max)
          throw new IllegalArgumentException(key + " must be " + min + "–" + max);
        return n;
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException(key + " must be an integer");
      }
    }

    byte[] hex(String key, int size) {
      try {
        String s = s(key);
        if ((s.length() & 1) != 0 || s.length() > 8192) throw new IllegalArgumentException();
        byte[] b = HexFormat.of().parseHex(s);
        if (size >= 0 && b.length != size) throw new IllegalArgumentException();
        return b;
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException(
            key
                + " must contain "
                + (size < 0 ? "valid" : size + " bytes of")
                + " hexadecimal data");
      }
    }

    long mask(String key, int bytes) {
      String s = s(key);
      if (!s.matches("[0-9a-fA-F]{1," + bytes * 2 + "}"))
        throw new IllegalArgumentException("Invalid alarm mask");
      return Long.parseUnsignedLong(s, 16);
    }
  }
}
