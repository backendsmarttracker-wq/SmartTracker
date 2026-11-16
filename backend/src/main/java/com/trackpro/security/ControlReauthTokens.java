package com.trackpro.security;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Short-lived password-confirmation tokens for engine control, bound to user, device and action.
 * Stored hashed in Redis (shared by every instance). A token authorises one command submission:
 * the first use records the command's Idempotency-Key, and only retries with that same key may reuse it.
 */
@Component
public class ControlReauthTokens {
    public static final Duration TTL=Duration.ofSeconds(120);
    public static final Set<String> ACTIONS=Set.of("IMMOBILISE","MOBILISE");
    static final DefaultRedisScript<Long> CONSUME=new DefaultRedisScript<>("""
        local v = redis.call('GET', KEYS[1])
        if not v then return 0 end
        local sep = string.find(v, '#', 1, true)
        local binding = v
        local used = ''
        if sep then binding = string.sub(v, 1, sep - 1); used = string.sub(v, sep + 1) end
        if binding ~= ARGV[1] then redis.call('DEL', KEYS[1]); return 0 end
        if used == '' then
          if ARGV[2] == '' then redis.call('DEL', KEYS[1]); return 1 end
          local ttl = redis.call('PTTL', KEYS[1])
          if ttl <= 0 then redis.call('DEL', KEYS[1]); return 0 end
          redis.call('SET', KEYS[1], binding .. '#' .. ARGV[2], 'PX', ttl)
          return 1
        end
        if used == ARGV[2] then return 1 end
        return 0
        """,Long.class);
    private static final SecureRandom RANDOM=new SecureRandom();
    private final StringRedisTemplate redis;
    public ControlReauthTokens(StringRedisTemplate redis){this.redis=redis;}

    static String key(String token){return "reauth:control:"+TokenHasher.sha256Hex(token);}
    static String binding(UUID user,UUID device,String action){return user+"|"+device+"|"+action.toUpperCase(Locale.ROOT);}

    public String issue(UUID user,UUID device,String action){
        if(!ACTIONS.contains(action))throw new IllegalArgumentException("Unsupported action");
        byte[] bytes=new byte[32];RANDOM.nextBytes(bytes);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        redis.opsForValue().set(key(token),binding(user,device,action),TTL);
        return token;
    }

    /** True only when the token matches this user, device and action and is unused (or reused by the same command key). */
    public boolean consume(String token,UUID user,UUID device,String action,String idempotencyKey){
        if(token==null||token.isBlank()||token.length()>128||!token.matches("[A-Za-z0-9_-]+"))return false;
        String key=idempotencyKey==null?"":idempotencyKey.trim();
        if(key.length()>64||!key.matches("[A-Za-z0-9-]*"))return false;
        Long result=redis.execute(CONSUME,List.of(key(token)),binding(user,device,action),key);
        return result!=null&&result==1L;
    }
}
