package com.trackpro.security;

import com.trackpro.controller.AuthController;
import com.trackpro.exception.*;
import com.trackpro.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AuthAbuseControllerTest {
    final AuthService auth=mock(AuthService.class);
    final AuthAbuseGuard guard=mock(AuthAbuseGuard.class);
    org.springframework.test.web.servlet.MockMvc mvc(){return MockMvcBuilders.standaloneSetup(new AuthController(auth,guard)).setControllerAdvice(new GlobalExceptionHandler()).build();}
    @Test void throttledLoginCannotReachPasswordAuthentication()throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Authentication temporarily limited")).when(guard).login(eq("user@example.test"),anyString());
        mvc().perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"user@example.test\",\"password\":\"test-input\"}"))
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After","60"));
        verifyNoInteractions(auth);
    }
    @Test void failedCredentialsIncrementTheSharedFailureState()throws Exception {
        when(auth.login(anyString(),anyString(),any())).thenThrow(new UnauthorizedException("Invalid credentials"));
        mvc().perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"user@example.test\",\"password\":\"test-input\"}"))
                .andExpect(status().isUnauthorized());
        verify(guard).failedLogin("user@example.test");verify(guard,never()).successfulLogin(anyString());
    }
    @Test void redisOutageReturnsServiceUnavailableBeforeRefresh()throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Authentication temporarily unavailable")).when(guard).refresh(anyString(),anyString());
        mvc().perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON).content("{\"refreshToken\":\"test-input\"}"))
                .andExpect(status().isServiceUnavailable());
        verifyNoInteractions(auth);
    }
}
