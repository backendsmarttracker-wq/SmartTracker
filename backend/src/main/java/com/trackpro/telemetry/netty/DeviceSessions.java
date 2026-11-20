package com.trackpro.telemetry.netty;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Open tracker connections by IMEI, so commands can be sent down the device's live GPRS link (as trackers expect)
 * instead of by SMS. Decoders register a connection when the tracker logs in; it is dropped when the socket closes.
 * Replies decoded on the socket are handed to the listener registered by the command service.
 */
public final class DeviceSessions {
    public enum Protocol { GT06, TELTONIKA }
    public record Reply(Integer serverFlag, String text) {}
    private record Session(Channel channel, Protocol protocol) {}

    private static final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();
    private static volatile BiConsumer<String, Reply> listener = (imei, reply) -> { };

    private DeviceSessions() { }

    static void register(String imei, Channel channel, Protocol protocol) {
        if (imei == null || channel == null) return;
        Session session = new Session(channel, protocol);
        SESSIONS.put(imei, session);
        channel.closeFuture().addListener(closed -> SESSIONS.remove(imei, session));
    }

    /** Protocol of the tracker's open connection, or empty when it is not connected right now. */
    public static Optional<Protocol> online(String imei) {
        Session session = imei == null ? null : SESSIONS.get(imei);
        return session != null && session.channel().isActive() ? Optional.of(session.protocol()) : Optional.empty();
    }

    /** Writes an encoded command to the tracker's open connection; false when it is not connected. */
    public static boolean send(String imei, byte[] packet) {
        Session session = imei == null ? null : SESSIONS.get(imei);
        if (session == null || !session.channel().isActive()) return false;
        session.channel().writeAndFlush(Unpooled.wrappedBuffer(packet));
        return true;
    }

    public static void onReply(BiConsumer<String, Reply> replies) { listener = replies == null ? (imei, reply) -> { } : replies; }

    static void reply(String imei, Integer serverFlag, String text) {
        if (imei == null || text == null) return;
        try { listener.accept(imei, new Reply(serverFlag, text)); } catch (RuntimeException ignored) { /* never break the socket */ }
    }
}
