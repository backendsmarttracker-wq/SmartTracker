package com.trackpro.mettax;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Short shared audio window; callers have independent cursors and cannot consume another user's
 * audio.
 */
@Component
public class MettaAudioBuffer {
  public record Chunk(
      long sequence, int payloadType, long timestamp, String encoding, String data, int fragment) {}

  private static final class Window {
    final ArrayDeque<Chunk> chunks = new ArrayDeque<>();
    Instant touched = Instant.now();
  }

  private final ConcurrentMap<String, Window> windows = new ConcurrentHashMap<>();
  private final AtomicLong counter = new AtomicLong();

  public void accept(UUID id, MettaMedia.Packet packet) {
    if (packet.dataType() == 4) {
      Window w = windows.computeIfAbsent(id + ":data:" + packet.channel(), k -> new Window());
      synchronized (w) {
        w.chunks.add(
            new Chunk(
                counter.incrementAndGet(),
                packet.payloadType(),
                0,
                "base64",
                Base64.getEncoder().encodeToString(packet.body()),
                packet.fragment()));
        while (w.chunks.size() > 100) w.chunks.removeFirst();
        w.touched = Instant.now();
      }
      return;
    }
    if (packet.dataType() != 3) return;
    if (packet.fragment() != 0)
      throw new IllegalArgumentException("Fragmented audio requires assembly before buffering");
    if (packet.payloadType() != 6 && packet.payloadType() != 7 && packet.payloadType() != 19)
      return;
    byte[] payload = packet.body();
    if (payload.length == 0) return;
    String encoding = "aac";
    if (packet.payloadType() != 19) {
      byte[] pcm = new byte[payload.length * 2];
      for (int i = 0; i < payload.length; i++) {
        short s = packet.payloadType() == 6 ? decodeAlaw(payload[i]) : decodeUlaw(payload[i]);
        pcm[2 * i] = (byte) s;
        pcm[2 * i + 1] = (byte) (s >> 8);
      }
      payload = pcm;
      encoding = "pcm_s16le";
    }
    Window w = windows.computeIfAbsent(id + ":" + packet.channel(), k -> new Window());
    synchronized (w) {
      w.chunks.add(
          new Chunk(
              counter.incrementAndGet(),
              packet.payloadType(),
              packet.timestamp(),
              encoding,
              Base64.getEncoder().encodeToString(payload),
              0));
      while (w.chunks.size() > 100) w.chunks.removeFirst();
      w.touched = Instant.now();
    }
  }

  public List<Chunk> read(UUID id, int channel, long after) {
    Window w = windows.get(id + ":" + channel);
    if (w == null) return List.of();
    synchronized (w) {
      long cursor = !w.chunks.isEmpty() && after > w.chunks.getLast().sequence() ? 0 : after;
      return w.chunks.stream().filter(c -> c.sequence() > cursor).toList();
    }
  }

  public List<Chunk> data(UUID id, int channel, long after) {
    Window w = windows.get(id + ":data:" + channel);
    if (w == null) return List.of();
    synchronized (w) {
      return w.chunks.stream().filter(c -> c.sequence() > after).toList();
    }
  }

  public static short decodeAlaw(byte input) {
    int a = (input & 255) ^ 0x55;
    int value = (a & 15) << 4;
    int segment = (a & 0x70) >> 4;
    if (segment == 0) value += 8;
    else if (segment == 1) value += 0x108;
    else {
      value += 0x108;
      value <<= segment - 1;
    }
    return (short) ((a & 0x80) != 0 ? value : -value);
  }

  public static short decodeUlaw(byte input) {
    int u = (~input) & 255;
    int value = ((u & 15) << 3) + 0x84;
    value <<= (u & 0x70) >> 4;
    return (short) ((u & 0x80) != 0 ? 0x84 - value : value - 0x84);
  }

  @Scheduled(fixedDelay = 60000)
  public void expire() {
    Instant cutoff = Instant.now().minusSeconds(120);
    windows.entrySet().removeIf(e -> e.getValue().touched.isBefore(cutoff));
  }
}
