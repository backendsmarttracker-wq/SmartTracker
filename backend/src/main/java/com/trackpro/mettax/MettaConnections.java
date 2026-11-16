package com.trackpro.mettax;

import static com.trackpro.mettax.MettaCodec.*;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

@Component
public class MettaConnections {
  public record Session(UUID deviceId, String terminal, int version, Channel channel) {}

  private final ConcurrentMap<UUID, Session> sessions = new ConcurrentHashMap<>();
  private final ConcurrentMap<UUID, AtomicInteger> sequences = new ConcurrentHashMap<>();

  public void authenticated(Session session) {
    Session old = sessions.put(session.deviceId(), session);
    if (old != null && old.channel() != session.channel()) old.channel().close();
  }

  public void disconnected(Session session) {
    sessions.remove(session.deviceId(), session);
  }

  public UUID resolve(String terminal) {
    String normalized = terminal.replaceFirst("^0+(?!$)", "");
    return sessions.values().stream()
        .filter(
            s ->
                s.channel().isActive()
                    && s.terminal().replaceFirst("^0+(?!$)", "").equals(normalized))
        .map(Session::deviceId)
        .findFirst()
        .orElseThrow(
            () ->
                new IllegalArgumentException(
                    "Media terminal has no authenticated control session"));
  }

  public Session current(UUID id) {
    Session s = sessions.get(id);
    return s != null && s.channel().isActive() ? s : null;
  }

  public boolean online(UUID id) {
    Session s = sessions.get(id);
    return s != null && s.channel().isActive();
  }

  public int sequence(UUID id) {
    return sequences
        .computeIfAbsent(id, k -> new AtomicInteger(32767))
        .updateAndGet(v -> v >= 65535 ? 32768 : v + 1);
  }

  public CompletionStage<Void> send(UUID id, int messageId, int sequence, byte[] body) {
    Session session = sessions.get(id);
    if (session == null || !session.channel().isActive())
      throw new IllegalStateException(
          "Camera must connect to the MettaX control port before using this feature");
    if (!session.channel().isWritable())
      throw new IllegalStateException("Camera connection is busy; retry shortly");
    int count = Math.max(1, (body.length + 1022) / 1023);
    CompletableFuture<Void> sent = new CompletableFuture<>();
    session
        .channel()
        .eventLoop()
        .execute(
            () -> {
              for (int part = 1; part <= count; part++) {
                byte[] chunk =
                    Arrays.copyOfRange(body, (part - 1) * 1023, Math.min(body.length, part * 1023));
                var future =
                    session
                        .channel()
                        .writeAndFlush(
                            Unpooled.wrappedBuffer(
                                encode(
                                    new Message(
                                        messageId,
                                        session.terminal(),
                                        sequence,
                                        session.version(),
                                        count,
                                        part,
                                        chunk))));
                future.addListener(
                    f -> {
                      if (!f.isSuccess()) sent.completeExceptionally(f.cause());
                    });
                if (part == count)
                  future.addListener(
                      f -> {
                        if (f.isSuccess()) sent.complete(null);
                      });
              }
            });
    return sent;
  }
}
