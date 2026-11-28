package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.security.*;
import com.trackpro.service.WorkspaceAccessService;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.BinaryWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

/** One-use tickets travel in the first frame, never URLs. Binary audio avoids per-frame HTTP latency. */
@Component
public class VideoCabinSocket extends BinaryWebSocketHandler implements AutoCloseable {
    private record Ticket(UUID cabin,UUID actor,long version,Instant expires){}
    public record Grant(String ticket,int expiresIn,String path){}
    private static final class Peer {final WebSocketSession socket;final long created=System.currentTimeMillis();final AtomicBoolean busy=new AtomicBoolean();Ticket ticket;long checked,statusAt;Peer(WebSocketSession socket){this.socket=new ConcurrentWebSocketSessionDecorator(socket,1000,32768);}}
    private final VideoCabinService cabin;private final WorkspaceAccessService access;private final ObjectMapper json;private final Map<String,Ticket> tickets=new ConcurrentHashMap<>();private final Map<String,Peer> peers=new ConcurrentHashMap<>();private final Map<UUID,String> viewers=new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor(task->{var thread=new Thread(task,"cabin-audio-timer");thread.setDaemon(true);return thread;});
    private final ThreadPoolExecutor io=new ThreadPoolExecutor(4,4,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(16),task->{var thread=new Thread(task,"cabin-audio-socket");thread.setDaemon(true);return thread;},new ThreadPoolExecutor.AbortPolicy());
    public VideoCabinSocket(VideoCabinService cabin,WorkspaceAccessService access,ObjectMapper json){this.cabin=cabin;this.access=access;this.json=json;timer.scheduleWithFixedDelay(this::tick,100,80,TimeUnit.MILLISECONDS);}
    public Grant ticket(UUID session){cabin.socketAccess(session);var snapshot=access.snapshot(CurrentUser.userId()).orElseThrow(()->new org.springframework.security.access.AccessDeniedException("Account unavailable"));tickets.values().removeIf(value->!value.expires().isAfter(Instant.now()));if(tickets.size()>=128)throw new com.trackpro.exception.BadRequestException("Audio connection ticket capacity reached");byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);tickets.put(token,new Ticket(session,snapshot.userId(),snapshot.tokenVersion(),Instant.now().plusSeconds(30)));return new Grant(token,30,"/ws/video-cabin");}
    @Override public void afterConnectionEstablished(WebSocketSession socket)throws Exception{socket.setBinaryMessageSizeLimit(1900);socket.setTextMessageSizeLimit(2048);if(peers.size()>=16){socket.close(CloseStatus.POLICY_VIOLATION);return;}peers.put(socket.getId(),new Peer(socket));}
    @Override protected void handleTextMessage(WebSocketSession socket,TextMessage message){var peer=peers.get(socket.getId());if(peer==null||peer.ticket!=null||message.getPayloadLength()>1024){try{socket.close(CloseStatus.POLICY_VIOLATION);}catch(IOException ignored){}return;}try{String token=json.readTree(message.getPayload()).path("ticket").asText();if(!token.matches("[A-Za-z0-9_-]{43}"))throw new IllegalArgumentException("Invalid ticket");var ticket=tickets.remove(token);if(ticket==null||!ticket.expires().isAfter(Instant.now()))throw new IllegalArgumentException("Expired ticket");peer.ticket=ticket;if(viewers.putIfAbsent(ticket.cabin(),socket.getId())!=null)throw new IllegalArgumentException("A private audio viewer is already connected");authorise(peer);peer.socket.sendMessage(new TextMessage("{\"state\":\"CONNECTED\",\"sampleRate\":8000}"));}catch(Exception denied){close(peer);}}
    @Override protected void handleBinaryMessage(WebSocketSession socket,BinaryMessage message)throws Exception{var peer=peers.get(socket.getId());if(peer==null||peer.ticket==null||message.getPayloadLength()<2||message.getPayloadLength()>1900){socket.close(CloseStatus.POLICY_VIOLATION);return;}try{authorise(peer);byte[] pcm=new byte[message.getPayloadLength()];message.getPayload().get(pcm);cabin.socketTalk(peer.ticket.cabin(),pcm);}catch(Exception denied){close(peer);}}
    private void authorise(Peer peer){if(peer.ticket==null)throw new IllegalArgumentException("Audio authentication required");long now=System.currentTimeMillis();if(now-peer.checked<500)return;var snapshot=access.snapshot(peer.ticket.actor()).orElseThrow(()->new IllegalArgumentException("Account unavailable"));if(snapshot.tokenVersion()!=peer.ticket.version()||!snapshot.permits("/api/v1/video/cabin/sessions","POST"))throw new IllegalArgumentException("Audio access revoked");asUser(snapshot,()->cabin.socketAccess(peer.ticket.cabin()));peer.checked=now;}
    private static void asUser(WorkspaceAccessService.Snapshot actor,Runnable work){var previous=SecurityContextHolder.getContext();var context=SecurityContextHolder.createEmptyContext();var principal=new TrackProUserPrincipal(actor.userId(),actor.email(),"",true,actor.roles());context.setAuthentication(new UsernamePasswordAuthenticationToken(principal,null,principal.getAuthorities()));try{SecurityContextHolder.setContext(context);work.run();}finally{SecurityContextHolder.setContext(previous);}}
    private void tick(){for(var peer:peers.values()){if(peer.ticket==null){if(System.currentTimeMillis()-peer.created>3000)close(peer);continue;}if(!peer.busy.compareAndSet(false,true))continue;try{io.execute(()->{try{authorise(peer);byte[] bytes=cabin.socketAudio(peer.ticket.cabin());if(bytes.length>0)peer.socket.sendMessage(new BinaryMessage(ByteBuffer.wrap(bytes)));}catch(Exception ended){close(peer);}finally{peer.busy.set(false);}});}catch(RejectedExecutionException full){peer.busy.set(false);close(peer);}}}
    private void close(Peer peer){try{peer.socket.close(CloseStatus.NORMAL);}catch(IOException ignored){}cleanup(peer.socket.getId());}
    private void cleanup(String socket){var peer=peers.remove(socket);if(peer!=null&&peer.ticket!=null&&viewers.remove(peer.ticket.cabin(),socket)){try{cabin.socketEnded(peer.ticket.cabin(),peer.ticket.actor());}catch(RuntimeException ignored){/* The persisted session expiry still revokes admission. */}}}
    @Override public void afterConnectionClosed(WebSocketSession socket,CloseStatus status){cleanup(socket.getId());}
    @Override public void handleTransportError(WebSocketSession socket,Throwable failure)throws Exception{var peer=peers.get(socket.getId());if(peer!=null)close(peer);else socket.close();}
    @Override @jakarta.annotation.PreDestroy public void close(){timer.shutdownNow();peers.values().forEach(this::close);tickets.clear();io.shutdownNow();}
}
