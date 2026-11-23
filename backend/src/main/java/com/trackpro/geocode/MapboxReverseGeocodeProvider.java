package com.trackpro.geocode;

import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.config.GeocodeProperties;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Server-held token; only rounded coordinates leave the server. */
@Component
public class MapboxReverseGeocodeProvider implements ReverseGeocodeProvider {
    private static final Logger log=LoggerFactory.getLogger(MapboxReverseGeocodeProvider.class);
    private final GeocodeProperties properties;
    private final RestClient client;
    public MapboxReverseGeocodeProvider(GeocodeProperties properties){
        this.properties=properties;
        var requests=new org.springframework.http.client.JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(properties.connect()).build());
        requests.setReadTimeout(properties.read());
        this.client=RestClient.builder().requestFactory(requests).baseUrl(properties.url()).build();
    }
    @Override public boolean enabled(){return properties.providerEnabled();}
    @Override public Optional<String> reverse(double lat,double lon){
        if(!enabled())return Optional.empty();
        try{
            String json=client.get().uri(uri->uri.path("/search/geocode/v6/reverse")
                    .queryParam("longitude",String.format(Locale.ROOT,"%.4f",lon))
                    .queryParam("latitude",String.format(Locale.ROOT,"%.4f",lat))
                    // Labels are retained in Redis and PostgreSQL; request storage-permitted results.
                    .queryParam("permanent",true)
                    .queryParam("access_token",properties.mapboxToken()).build())
                    .retrieve().body(String.class);
            JsonNode body=json==null?null:new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            JsonNode feature=body==null?null:body.path("features").path(0).path("properties");
            String label=feature==null?"":feature.path("full_address").asText("").trim();
            if(label.isEmpty()&&feature!=null){
                String name=feature.path("name").asText("").trim(),context=feature.path("place_formatted").asText("").trim();
                label=name.isEmpty()?context:context.isEmpty()?name:name+", "+context;
            }
            return label.isEmpty()?Optional.empty():Optional.of(label.length()>300?label.substring(0,300):label);
        }catch(RuntimeException | java.io.IOException failed){
            // Never include the exception message or URI: the request URI carries the provider credential.
            log.warn("Reverse geocoding provider call failed: {}",failed.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
