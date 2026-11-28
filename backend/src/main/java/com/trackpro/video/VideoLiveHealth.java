package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.*;
import org.springframework.stereotype.Component;

@Component("nativeVideo") @ConditionalOnProperty(name="trackpro.video.live.enabled",havingValue="true")
public class VideoLiveHealth implements HealthIndicator {
    private final VideoLiveProperties properties;private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofMillis(750)).followRedirects(HttpClient.Redirect.NEVER).build();
    public VideoLiveHealth(VideoLiveProperties properties,ObjectMapper json){this.properties=properties;this.json=json;}
    @Override public Health health(){
        try{var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+properties.apiPort()+"/v3/paths/list?itemsPerPage=1")).timeout(Duration.ofMillis(750)).GET().build();var response=http.send(request,HttpResponse.BodyHandlers.ofInputStream());try(var input=response.body()){byte[] bytes=input.readNBytes(65537);if(response.statusCode()==200&&bytes.length<=65536&&json.readTree(bytes).path("items").isArray())return Health.up().build();}}
        catch(java.io.IOException unavailable){}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
        return Health.down().withDetail("reason","Private video service is unavailable").build();
    }
}
