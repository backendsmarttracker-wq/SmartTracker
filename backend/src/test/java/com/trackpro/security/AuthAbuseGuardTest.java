package com.trackpro.security;

import com.trackpro.repository.RefreshTokenRepository;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Guard wiring and fail-closed behavior; Lua execution/expiry requires isolated Redis verification. */
class AuthAbuseGuardTest {
    final StringRedisTemplate redis=mock(StringRedisTemplate.class);
    final RefreshTokenRepository tokens=mock(RefreshTokenRepository.class);
    AuthAbuseGuard guard(){return new AuthAbuseGuard(redis,tokens,new MockEnvironment());}
    void countersPass(){when(redis.execute(eq(AuthAbuseGuard.WINDOW),anyList())).thenReturn(1L);}
    @Test void excessiveIpTrafficStopsBeforeAccountLookup() {
        when(redis.execute(eq(AuthAbuseGuard.WINDOW),anyList())).thenReturn(121L);
        var rejection=assertThrows(ResponseStatusException.class,()->guard().refresh(UUID.randomUUID().toString(),"127.0.0.1"));
        assertEquals(429,rejection.getStatusCode().value());verifyNoInteractions(tokens);
    }
    @Test void loginChecksNormalisedAccountLimitAndLock() {
        countersPass();String account=AuthAbuseGuard.account("user@example.test");
        when(redis.hasKey("auth:lock:"+account)).thenReturn(true);
        assertEquals(429,assertThrows(ResponseStatusException.class,()->guard().login(" USER@example.test ","127.0.0.1")).getStatusCode().value());
        verify(redis).execute(AuthAbuseGuard.WINDOW,List.of("auth:rate:login:account:"+account));
    }
    @Test void refreshUsesTheAccountNotThePresentedTokenForItsAccountBudget() {
        countersPass();UUID id=UUID.randomUUID();String raw=UUID.randomUUID().toString();
        when(tokens.findUserIdByTokenHash(TokenHasher.sha256Hex(raw))).thenReturn(Optional.of(id));
        guard().refresh(raw,"127.0.0.1");verify(redis).execute(AuthAbuseGuard.WINDOW,List.of("auth:rate:refresh:account:"+id));
    }
    @Test void redisFailureAndMissingScriptResultFailClosed() {
        assertEquals(503,assertThrows(ResponseStatusException.class,()->guard().login("user@example.test","127.0.0.1")).getStatusCode().value());
        when(redis.execute(eq(AuthAbuseGuard.WINDOW),anyList())).thenThrow(new IllegalStateException("unavailable"));
        assertEquals(503,assertThrows(ResponseStatusException.class,()->guard().refresh(UUID.randomUUID().toString(),"127.0.0.1")).getStatusCode().value());
    }
    @Test void failureAndSuccessUseOnlyHashedAccountKeys() {
        String account=AuthAbuseGuard.account("user@example.test");
        when(redis.execute(eq(AuthAbuseGuard.FAILURE),anyList())).thenReturn(30L);
        guard().failedLogin("USER@example.test");guard().successfulLogin("user@example.test");
        verify(redis).execute(AuthAbuseGuard.FAILURE,List.of("auth:fail:"+account,"auth:lock:"+account));
        verify(redis).delete(List.of("auth:fail:"+account,"auth:lock:"+account));
    }
    @Test void onlyIsolatedPreviewCanBypassRedis() {
        var env=new MockEnvironment().withProperty("spring.datasource.url","jdbc:h2:mem:test").withProperty("server.address","127.0.0.1");env.setActiveProfiles("local-preview");
        new AuthAbuseGuard(redis,tokens,env).login("user@example.test","127.0.0.1");verifyNoInteractions(redis);
        env.setActiveProfiles("prod","local-preview");
        assertThrows(ResponseStatusException.class,()->new AuthAbuseGuard(redis,tokens,env).login("user@example.test","127.0.0.1"));
    }
}
