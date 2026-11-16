package com.trackpro.config;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.*;
import org.springframework.http.server.*;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.support.OriginHandshakeInterceptor;
import org.springframework.web.socket.config.annotation.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebSocketOriginsTest {
    final AllowedOrigins origins=new AllowedOrigins(new MockEnvironment().withProperty("TRACKPRO_ALLOWED_ORIGINS","https://smarttracker.cloud"));
    @Test void bothEndpointsUseTheExactAllowlist() {
        var registry=mock(StompEndpointRegistry.class);
        var registration=mock(StompWebSocketEndpointRegistration.class);
        when(registry.addEndpoint(any(String[].class))).thenReturn(registration);
        when(registration.setAllowedOrigins(any(String[].class))).thenReturn(registration);
        new WebSocketConfig(null,origins).registerStompEndpoints(registry);
        verify(registry).addEndpoint("/ws/websocket");verify(registry).addEndpoint("/ws/tracking");
        verify(registration,times(2)).setAllowedOrigins("https://smarttracker.cloud");
        verify(registration,never()).setAllowedOriginPatterns(any(String[].class));
    }
    @Test void frameworkHandshakeRejectsAnUnlistedOrigin()throws Exception {
        var interceptor=new OriginHandshakeInterceptor(origins.values());
        for(String origin:List.of("https://smarttracker.cloud","https://unlisted-preview.vercel.app")) {
            var request=new MockHttpServletRequest("GET","/ws/websocket");request.setServerName("api.smarttracker.cloud");request.addHeader("Origin",origin);
            var response=new MockHttpServletResponse();
            boolean accepted=interceptor.beforeHandshake(new ServletServerHttpRequest(request),new ServletServerHttpResponse(response),mock(WebSocketHandler.class),new HashMap<>());
            assertEquals(origin.equals("https://smarttracker.cloud"),accepted);
            if(!accepted)assertEquals(403,response.getStatus());
        }
    }
}
