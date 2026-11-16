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
            String coordinates=String.format(Locale.ROOT,"%.4f,%.4f",lon,lat);
            JsonNode body=client.get().uri(uri->uri.path("/geocoding/v5/mapbox.places/"+coordinates+".json")
                    .queryParam("limit",1).queryParam("types","address,poi,neighborhood,locality,place")
                    .queryParam("access_token",properties.mapboxToken()).build())
                    .retrieve().body(JsonNode.class);
            String label=body==null?"":body.path("features").path(0).path("place_name").asText("").trim();
            return label.isEmpty()?Optional.empty():Optional.of(label.length()>300?label.substring(0,300):label);
        }catch(RuntimeException failed){
            // Never include the exception message or URI: the request URI carries the provider credential.
            log.warn("Reverse geocoding provider call failed: {}",failed.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
