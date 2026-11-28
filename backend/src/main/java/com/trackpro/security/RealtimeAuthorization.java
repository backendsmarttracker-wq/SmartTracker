package com.trackpro.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.service.WorkspaceAccessService;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.messaging.*;
import org.springframework.messaging.simp.stomp.*;
import org.springframework.messaging.support.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class RealtimeAuthorization {
    private record Session(UUID userId,long version) {}
    private static final Pattern DEVICE=Pattern.compile("^/topic/devices/([a-fA-F0-9-]{36})/(telemetry|fuel|alerts|location)$");
    private static final Pattern ACCOUNT=Pattern.compile("^/topic/accounts/([a-fA-F0-9-]{36})/(telemetry|alerts|locations)$");
    private static final List<String> FLEET_WIDE=List.of("/topic/telemetry","/topic/alerts","/topic/locations");
    private static final Pattern ORGANISATION=Pattern.compile("^/topic/org/([a-fA-F0-9-]{36})/driver-scores$");
    private final Map<String,Session> sessions=new ConcurrentHashMap<>();
    private final JwtService jwt;private final WorkspaceAccessService access;private final ObjectMapper mapper;
    private final RealtimeFleetAccess fleet;
    /*
     * Delivery decisions are reused for a short, bounded time per viewer. Without this, every message costs each
     * viewer an account snapshot, an account-scope walk, a scoped device lookup and a licence check, which competes
     * with ingestion for database connections. CONNECT and SUBSCRIBE are always checked fresh; a revoked or changed
     * permission stops deliveries within the cache period. The capture-time boundary is applied to every message.
     */
    private record Timed<T>(T value,long expiresAt){}
    private record GrantKey(UUID user,UUID device,String module){}
    private static final int CACHE_LIMIT=50_000;
    private final long ttlMillis;private final java.time.Clock clock;
    private final Map<UUID,Timed<Optional<WorkspaceAccessService.Snapshot>>> snapshotCache=new ConcurrentHashMap<>();
    private final Map<GrantKey,Timed<RealtimeFleetAccess.DeviceGrant>> grantCache=new ConcurrentHashMap<>();
    /** No reuse: every delivery is checked against the database. */
    public RealtimeAuthorization(JwtService jwt,WorkspaceAccessService access,ObjectMapper mapper,RealtimeFleetAccess fleet){this(jwt,access,mapper,fleet,java.time.Duration.ZERO,java.time.Clock.systemUTC());}
    @org.springframework.beans.factory.annotation.Autowired
    public RealtimeAuthorization(JwtService jwt,WorkspaceAccessService access,ObjectMapper mapper,RealtimeFleetAccess fleet,
            @org.springframework.beans.factory.annotation.Value("${trackpro.realtime.authorization-cache:PT5S}") java.time.Duration cache){this(jwt,access,mapper,fleet,cache,java.time.Clock.systemUTC());}
    RealtimeAuthorization(JwtService jwt,WorkspaceAccessService access,ObjectMapper mapper,RealtimeFleetAccess fleet,java.time.Duration cache,java.time.Clock clock){
        if(cache.isNegative()||cache.compareTo(java.time.Duration.ofSeconds(30))>0)throw new IllegalArgumentException("trackpro.realtime.authorization-cache must be between 0 and 30 seconds");
        this.jwt=jwt;this.access=access;this.mapper=mapper;this.fleet=fleet;this.ttlMillis=cache.toMillis();this.clock=clock;
    }
    private <K,V> V reuse(Map<K,Timed<V>> cache,K key,java.util.function.Supplier<V> load){
        long now=clock.millis();var hit=cache.get(key);if(hit!=null&&hit.expiresAt()>now)return hit.value();
        V value=load.get();
        if(cache.size()>=CACHE_LIMIT){cache.values().removeIf(entry->entry.expiresAt()<=now);if(cache.size()>=CACHE_LIMIT)cache.clear();}
        cache.put(key,new Timed<>(value,now+ttlMillis));return value;
    }
    private Optional<WorkspaceAccessService.Snapshot> snapshot(UUID user,boolean delivery){
        return delivery&&ttlMillis>0?reuse(snapshotCache,user,()->access.snapshot(user)):access.snapshot(user);
    }
    private RealtimeFleetAccess.DeviceGrant grant(UUID user,UUID device,String module){
        return ttlMillis>0?reuse(grantCache,new GrantKey(user,device,module),()->fleet.deviceGrant(user,device,module)):fleet.deviceGrant(user,device,module);
    }
    // Existing mobile releases send signed API tokens in STOMP headers.
    // Keep those clients authenticated while newer clients adopt short-lived tickets.
    private io.jsonwebtoken.Claims connectionClaims(String token){
        try{return jwt.parseSocketTicket(token);}
        catch(io.jsonwebtoken.JwtException notTicket){return jwt.parseAndValidate(token);}
    }
    public ChannelInterceptor inbound(){return new ChannelInterceptor(){
        @Override public Message<?> preSend(Message<?> message,MessageChannel channel){
            var headers=MessageHeaderAccessor.getAccessor(message,StompHeaderAccessor.class);if(headers==null)return message;var command=headers.getCommand();String id=headers.getSessionId();
            if(command==StompCommand.CONNECT){
                try{String bearer=headers.getFirstNativeHeader("authorization");if(bearer==null)bearer=headers.getFirstNativeHeader("Authorization");if(bearer==null||!bearer.startsWith("Bearer "))throw new AccessDeniedException("A realtime ticket is required");var claims=connectionClaims(bearer.substring(7));UUID userId=jwt.subjectAsUserId(claims);var snapshot=access.snapshot(userId).orElseThrow();long version=claims.get("version") instanceof Number number?number.longValue():0;if(version!=snapshot.tokenVersion()||!snapshot.permits("/api/v1/live-tracking/objects","GET"))throw new AccessDeniedException("Realtime access changed");var principal=new TrackProUserPrincipal(userId,snapshot.email(),"",true,snapshot.roles());headers.setUser(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));sessions.put(id,new Session(userId,version));}
                catch(Exception denied){throw new AccessDeniedException("Realtime authentication required");}
            }else if(command==StompCommand.SUBSCRIBE){if(!allowed(id,headers.getDestination(),null,false))throw new AccessDeniedException("This realtime subscription is not available");}
            else if(command==StompCommand.SEND)throw new AccessDeniedException("Client publishing is not available");
            else if(command==StompCommand.DISCONNECT)sessions.remove(id);
            return message;
        }
    };}
    public ChannelInterceptor outbound(){return new ChannelInterceptor(){
        @Override public Message<?> preSend(Message<?> message,MessageChannel channel){var headers=StompHeaderAccessor.wrap(message);if(headers.getMessageType()==org.springframework.messaging.simp.SimpMessageType.MESSAGE&&!allowed(headers.getSessionId(),headers.getDestination(),message.getPayload(),true))return null;return message;}
    };}
    public void disconnected(String sessionId){sessions.remove(sessionId);}
    private boolean allowed(String sessionId,String destination,Object payload,boolean delivery){
        try{
            var session=sessions.get(sessionId);if(session==null||destination==null)return false;var snapshot=snapshot(session.userId(),delivery).orElse(null);if(snapshot==null||snapshot.tokenVersion()!=session.version())return false;
            boolean root=snapshot.roles().contains("SUPER_ADMIN");if(destination.equals("/topic/admin/device-activation"))return root;
            var orgMatch=ORGANISATION.matcher(destination);if(orgMatch.matches()){
                if(!snapshot.permits("/api/v1/scorecards","GET"))return false;
                UUID organisation=UUID.fromString(orgMatch.group(1));
                if(!delivery)return fleet.organisation(session.userId(),organisation);
                var body=body(payload);
                return fleet.driverScore(session.userId(),organisation,UUID.fromString(body.path("driverId").asText()),UUID.fromString(body.path("tripId").asText()));
            }
            if(!snapshot.permits("/api/v1/live-tracking/objects","GET"))return false;
            var match=DEVICE.matcher(destination);UUID deviceId;String module="control";
            if(match.matches()){if(match.group(2).equals("fuel")){if(!snapshot.permits("/api/v1/telemetry/fuel/latest","GET"))return false;module="fuel";}deviceId=UUID.fromString(match.group(1));}
            else{
                var account=ACCOUNT.matcher(destination);
                if(account.matches()){
                    // An account topic carries every device of that account: only viewers who may read the account subscribe.
                    if(!delivery)return fleet.organisation(session.userId(),UUID.fromString(account.group(1)));
                }else if(FLEET_WIDE.contains(destination)){
                    // Fleet-wide topics carry every tenant's data, so only whole-platform readers may subscribe.
                    if(!delivery)return fleet.global(session.userId());
                }else return false;
                deviceId=UUID.fromString(body(payload).path("deviceId").asText());
            }
            if(delivery){
                var body=body(payload);
                if(match.matches()&&(!body.hasNonNull("deviceId")||!deviceId.toString().equalsIgnoreCase(body.path("deviceId").asText())))return false;
                if(destination.endsWith("/alerts")&&body.path("alertType").asText().contains("FUEL")){
                    if(!snapshot.permits("/api/v1/telemetry/fuel/latest","GET"))return false;module="fuel";
                }
                if(destination.endsWith("/alerts")&&(body.path("alertType").asText().equals("DASHCAM_ALERT")||body.path("alertType").asText().startsWith("VIDEO_"))){
                    if(!snapshot.permits("/api/v1/dashcams","GET"))return false;module="video";
                }
                return grant(session.userId(),deviceId,module).permits(capturedAt(body));
            }
            return fleet.device(session.userId(),deviceId,module);
        }catch(Exception denied){return false;}
    }
    private java.time.Instant capturedAt(com.fasterxml.jackson.databind.JsonNode body){
        for(String name:List.of("eventTime","alertTime","recordedAt")){
            var value=body.get(name);if(value==null||value.isNull())continue;
            if(value.isTextual())return java.time.Instant.parse(value.asText());
            if(value.isNumber()){
                var seconds=value.decimalValue();long whole=seconds.longValue();
                return java.time.Instant.ofEpochSecond(whole,seconds.subtract(java.math.BigDecimal.valueOf(whole)).movePointRight(9).longValue());
            }
            throw new IllegalArgumentException("Invalid capture time");
        }
        return null;
    }
    private com.fasterxml.jackson.databind.JsonNode body(Object payload)throws java.io.IOException{return payload instanceof byte[] bytes?mapper.readTree(bytes):payload instanceof String text?mapper.readTree(text):mapper.valueToTree(payload);}
}
