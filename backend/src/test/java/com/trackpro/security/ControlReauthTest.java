package com.trackpro.security;

import com.trackpro.controller.ReauthController;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.UserRepository;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Wiring, binding and fail-closed behaviour. Lua single-use semantics require isolated Redis verification. */
class ControlReauthTest {
    final UUID user=UUID.randomUUID(),device=UUID.randomUUID();
    final StringRedisTemplate redis=mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked") final ValueOperations<String,String> values=mock(ValueOperations.class);
    final ControlReauthTokens tokens=mock(ControlReauthTokens.class);
    void authenticated(){var principal=new TrackProUserPrincipal(user,"user@example.test","",true,List.of("ADMIN"));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}

    @Test void issuedTokenIsStoredHashedAndBoundToUserDeviceAndAction(){
        when(redis.opsForValue()).thenReturn(values);
        String token=new ControlReauthTokens(redis).issue(user,device,"IMMOBILISE");
        assertTrue(token.matches("[A-Za-z0-9_-]{43}"));
        verify(values).set(ControlReauthTokens.key(token),user+"|"+device+"|IMMOBILISE",ControlReauthTokens.TTL);
        assertFalse(ControlReauthTokens.key(token).contains(token));
        assertThrows(IllegalArgumentException.class,()->new ControlReauthTokens(redis).issue(user,device,"REBOOT"));
    }
    @Test void consumePassesTheExpectedBindingAndCommandKeyAndFailsClosed(){
        var store=new ControlReauthTokens(redis);
        when(redis.execute(eq(ControlReauthTokens.CONSUME),eq(List.of(ControlReauthTokens.key("abc"))),eq(user+"|"+device+"|MOBILISE"),eq("key-1"))).thenReturn(1L);
        assertTrue(store.consume("abc",user,device,"MOBILISE","key-1"));
        assertFalse(store.consume("abc",user,device,"IMMOBILISE","key-1"),"action mismatch");
        assertFalse(store.consume("abc",user,UUID.randomUUID(),"MOBILISE","key-1"),"device mismatch");
        assertFalse(store.consume(null,user,device,"MOBILISE","key-1"));
        assertFalse(store.consume("bad token!",user,device,"MOBILISE","key-1"));
        verify(redis,times(3)).execute(eq(ControlReauthTokens.CONSUME),anyList(),any(),any());
    }
    @Test void interceptorRejectsMissingOrInvalidTokensAndAcceptsBoundOnes()throws Exception{
        authenticated();var interceptor=new ControlReauthInterceptor(tokens,true);
        var missing=new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(new MockHttpServletRequest("POST","/api/v1/devices/"+device+"/immobilise"),missing,null));
        assertEquals(403,missing.getStatus());assertEquals("{\"message\":\"Password confirmation required\"}",missing.getContentAsString());
        var request=new MockHttpServletRequest("POST","/api/v1/devices/"+device+"/mobilise");
        request.addHeader("X-Reauth-Token","t");request.addHeader("Idempotency-Key","k");
        when(tokens.consume("t",user,device,"MOBILISE","k")).thenReturn(true);
        assertTrue(interceptor.preHandle(request,new MockHttpServletResponse(),null));
        verify(tokens).consume("t",user,device,"MOBILISE","k");
    }
    @Test void interceptorIsInertWhenDisabledOrUnauthenticated()throws Exception{
        assertTrue(new ControlReauthInterceptor(tokens,true).preHandle(new MockHttpServletRequest("POST","/api/v1/devices/"+device+"/immobilise"),new MockHttpServletResponse(),null));
        authenticated();
        assertTrue(new ControlReauthInterceptor(tokens,false).preHandle(new MockHttpServletRequest("POST","/api/v1/devices/"+device+"/immobilise"),new MockHttpServletResponse(),null));
        verifyNoInteractions(tokens);
    }
    @Test void reauthIssuesTokenOnlyForTheCurrentUsersCorrectPassword(){
        authenticated();
        var encoder=new BCryptPasswordEncoder(4);var users=mock(UserRepository.class);var abuse=mock(AuthAbuseGuard.class);
        var entity=new UserEntity();entity.setEmail("user@example.test");entity.setPasswordHash(encoder.encode("correct horse"));entity.setEnabled(true);
        when(users.findById(user)).thenReturn(Optional.of(entity));when(tokens.issue(user,device,"IMMOBILISE")).thenReturn("issued");
        var controller=new ReauthController(users,encoder,abuse,tokens);
        var ok=controller.reauth(new ReauthController.ReauthRequest("correct horse",device,"IMMOBILISE"));
        assertEquals("issued",ok.get("token"));assertEquals(120L,ok.get("expiresInSeconds"));
        verify(abuse).reauth(user,"user@example.test");verify(abuse).successfulLogin("user@example.test");
        var wrong=assertThrows(ResponseStatusException.class,()->controller.reauth(new ReauthController.ReauthRequest("guess",device,"IMMOBILISE")));
        assertEquals(403,wrong.getStatusCode().value(),"wrong password must not look like an expired session");
        assertEquals("Password is incorrect",wrong.getReason());
        verify(abuse).failedLogin("user@example.test");verify(tokens,times(1)).issue(any(),any(),any());
    }
    @Test void reauthRequiresAnAuthenticatedEnabledUserAndHonoursLimits(){
        var users=mock(UserRepository.class);var abuse=mock(AuthAbuseGuard.class);
        var controller=new ReauthController(users,new BCryptPasswordEncoder(4),abuse,tokens);
        assertThrows(com.trackpro.exception.UnauthorizedException.class,()->controller.reauth(new ReauthController.ReauthRequest("x",device,"MOBILISE")));
        authenticated();var entity=new UserEntity();entity.setEmail("user@example.test");entity.setPasswordHash("x");entity.setEnabled(true);
        when(users.findById(user)).thenReturn(Optional.of(entity));
        doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS)).when(abuse).reauth(user,"user@example.test");
        assertEquals(429,assertThrows(ResponseStatusException.class,()->controller.reauth(new ReauthController.ReauthRequest("x",device,"MOBILISE"))).getStatusCode().value());
        verifyNoInteractions(tokens);
    }
}
