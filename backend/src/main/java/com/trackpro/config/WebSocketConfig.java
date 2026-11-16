package com.trackpro.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {
    private final com.trackpro.security.RealtimeAuthorization authorization;
    private final AllowedOrigins origins;
    public WebSocketConfig(com.trackpro.security.RealtimeAuthorization authorization,AllowedOrigins origins){this.authorization=authorization;this.origins=origins;}
    @Override public void configureClientInboundChannel(org.springframework.messaging.simp.config.ChannelRegistration registration){registration.interceptors(authorization.inbound());}
    @Override public void configureClientOutboundChannel(org.springframework.messaging.simp.config.ChannelRegistration registration){registration.interceptors(authorization.outbound());}
    @org.springframework.context.event.EventListener
    public void disconnected(org.springframework.web.socket.messaging.SessionDisconnectEvent event){authorization.disconnected(event.getSessionId());}
    @Override public void configureWebSocketTransport(org.springframework.web.socket.config.annotation.WebSocketTransportRegistration registration){registration.setTimeToFirstMessage(10000).setMessageSizeLimit(65536).setSendTimeLimit(15000).setSendBufferSizeLimit(524288);}
    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws/websocket").setAllowedOrigins(origins.array());
        registry.addEndpoint("/ws/tracking").setAllowedOrigins(origins.array()).withSockJS();
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.setApplicationDestinationPrefixes("/app");
        registry.enableSimpleBroker("/topic");
    }
}
