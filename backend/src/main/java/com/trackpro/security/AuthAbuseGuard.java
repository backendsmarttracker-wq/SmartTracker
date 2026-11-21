package com.trackpro.security;

import com.trackpro.repository.RefreshTokenRepository;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/** Shared Redis counters. No client-supplied forwarding header is trusted here. */
@Component
public class AuthAbuseGuard {
    static final DefaultRedisScript<Long> WINDOW=new DefaultRedisScript<>("""
        local count = redis.call('INCR', KEYS[1])
        if count == 1 then redis.call('EXPIRE', KEYS[1], 60) end
        return count
        """,Long.class);
    static final DefaultRedisScript<Long> FAILURE=new DefaultRedisScript<>("""
        local count = redis.call('INCR', KEYS[1])
        if count == 1 then redis.call('EXPIRE', KEYS[1], 3600) end
        if count >= 5 then
          local delay = math.min(900, 30 * (2 ^ math.min(count - 5, 5)))
          redis.call('SET', KEYS[2], '1', 'EX', delay)
          return delay
        end
        return 0
        """,Long.class);
    private final StringRedisTemplate redis;
    private final RefreshTokenRepository tokens;
    private final boolean preview;
    public AuthAbuseGuard(StringRedisTemplate redis,RefreshTokenRepository tokens,Environment env) {
        this.redis=redis;this.tokens=tokens;
        var profiles=Set.of(env.getActiveProfiles());
        preview=profiles.contains("local-preview")&&!profiles.contains("prod")
                &&env.getProperty("spring.datasource.url","").startsWith("jdbc:h2:")
                &&env.getProperty("server.address","").equals("127.0.0.1");
    }
    public void login(String email,String remoteAddress) {
        if(preview)return;
        String account=account(email);
        limited("login:ip:"+TokenHasher.sha256Hex(remoteAddress),30);
        limited("login:account:"+account,10);
        try{if(Boolean.TRUE.equals(redis.hasKey("auth:lock:"+account)))throw throttled();}
        catch(ResponseStatusException rejected){throw rejected;}
        catch(Exception unavailable){throw unavailable();}
    }
    /** Password re-confirmation shares the login lockout so it cannot be used to bypass it. */
    public void reauth(UUID userId,String email) {
        if(preview)return;
        limited("reauth:account:"+userId,10);
        try{if(Boolean.TRUE.equals(redis.hasKey("auth:lock:"+account(email))))throw throttled();}
        catch(ResponseStatusException rejected){throw rejected;}
        catch(Exception unavailable){throw unavailable();}
    }
    public void refresh(String raw,String remoteAddress) {
        if(preview)return;
        limited("refresh:ip:"+TokenHasher.sha256Hex(remoteAddress),120);
        tokens.findUserIdByTokenHash(TokenHasher.sha256Hex(raw))
                .ifPresent(id->limited("refresh:account:"+id,60));
    }
    public void failedLogin(String email) {
        if(preview)return;
        try{Long result=redis.execute(FAILURE,List.of("auth:fail:"+account(email),"auth:lock:"+account(email)));if(result==null)throw unavailable();}
        catch(ResponseStatusException rejected){throw rejected;}
        catch(Exception unavailable){throw unavailable();}
    }
    public void locationShare(String tokenHash, String remoteAddress) {
        limited("location-share:token:" + tokenHash, 120);
        limited("location-share:ip:" + TokenHasher.sha256Hex(remoteAddress), 6000);
    }
    public void successfulLogin(String email) {
        if(preview)return;
        try{redis.delete(List.of("auth:fail:"+account(email),"auth:lock:"+account(email)));}
        catch(Exception unavailable){throw unavailable();}
    }
    private void limited(String suffix,long maximum) {
        try{Long count=redis.execute(WINDOW,List.of("auth:rate:"+suffix));if(count==null)throw unavailable();if(count>maximum)throw throttled();}
        catch(ResponseStatusException rejected){throw rejected;}
        catch(Exception unavailable){throw unavailable();}
    }
    static String account(String email){return TokenHasher.sha256Hex(email.trim().toLowerCase(Locale.ROOT));}
    private static ResponseStatusException throttled(){return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Authentication temporarily limited. Retry later.");}
    private static ResponseStatusException unavailable(){return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Authentication temporarily unavailable");}
}
