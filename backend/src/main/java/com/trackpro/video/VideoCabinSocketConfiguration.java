package com.trackpro.video;
import com.trackpro.config.AllowedOrigins;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.*;
@Configuration @EnableWebSocket
public class VideoCabinSocketConfiguration implements WebSocketConfigurer {
    private final VideoCabinSocket socket;private final AllowedOrigins origins;
    public VideoCabinSocketConfiguration(VideoCabinSocket socket,AllowedOrigins origins){this.socket=socket;this.origins=origins;}
    @Override public void registerWebSocketHandlers(WebSocketHandlerRegistry registry){registry.addHandler(socket,"/ws/video-cabin").setAllowedOrigins(origins.array());}
}
