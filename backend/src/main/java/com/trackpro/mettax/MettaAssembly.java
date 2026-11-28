package com.trackpro.mettax;

import static com.trackpro.mettax.MettaCodec.*;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.*;

/** Per-connection bounded reassembly; repeated packets cannot overwrite different data. */
public final class MettaAssembly {
  private record Pending(Message first, Instant started, Map<Integer, byte[]> parts) {}

  private final Map<String, Pending> pending = new HashMap<>();
  private final int maximumPending,maximumBytes;
  public MettaAssembly(){this(8,Integer.MAX_VALUE);}
  public MettaAssembly(int maximumPending,int maximumBytes){if(maximumPending<1||maximumPending>8||maximumBytes<1023)throw new IllegalArgumentException("Invalid reassembly budget");this.maximumPending=maximumPending;this.maximumBytes=maximumBytes;}

  public java.util.List<Integer> missing(Message message) {
    Pending p = pending.get(message.terminal() + ":" + message.id() + ":" + message.sequence());
    if (p == null) return java.util.List.of();
    java.util.List<Integer> missing = new java.util.ArrayList<>();
    for (int i = 1; i <= message.total(); i++) if (!p.parts().containsKey(i)) missing.add(i);
    return missing;
  }

  public Message accept(Message message) {
    pending
        .entrySet()
        .removeIf(e -> e.getValue().started().isBefore(Instant.now().minusSeconds(60)));
    if (message.total() == 1) return message;
    String key = message.terminal() + ":" + message.id() + ":" + message.sequence();
    if (!pending.containsKey(key) && pending.size() >= maximumPending)
      throw new IllegalArgumentException("Too many fragmented reports");
    Pending p =
        pending.computeIfAbsent(key, k -> new Pending(message, Instant.now(), new HashMap<>()));
    if (p.first().total() != message.total() || p.first().version() != message.version())
      throw new IllegalArgumentException("Inconsistent fragment header");
    if(!p.parts().containsKey(message.part())){
      long used=message.body().length;for(var entry:pending.values())for(byte[] bytes:entry.parts().values())used+=bytes.length;
      if(used>maximumBytes)throw new IllegalArgumentException("Report reassembly byte budget exceeded");
    }
    byte[] old = p.parts().putIfAbsent(message.part(), message.body());
    if (old != null && !Arrays.equals(old, message.body()))
      throw new IllegalArgumentException("Conflicting fragment");
    if (p.parts().size() != message.total()) return null;
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    for (int i = 1; i <= message.total(); i++) body.writeBytes(p.parts().get(i));
    pending.remove(key);
    return new Message(
        message.id(),
        message.terminal(),
        message.sequence(),
        message.version(),
        1,
        1,
        body.toByteArray());
  }
}
