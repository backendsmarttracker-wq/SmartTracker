package com.trackpro.geocode;

import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.config.GeocodeProperties;
import java.util.Optional;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Private regional Nominatim when configured; otherwise the existing Mapbox provider. */
@Component @Primary
public class ConfiguredReverseGeocodeProvider implements ReverseGeocodeProvider {
    private final MapboxReverseGeocodeProvider mapbox;
    private final RestClient nominatim;
    public ConfiguredReverseGeocodeProvider(GeocodeProperties properties,MapboxReverseGeocodeProvider mapbox){
        this.mapbox=mapbox;
        var factory=new org.springframework.http.client.JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(properties.connect()).build());
        factory.setReadTimeout(properties.read());
        nominatim=properties.nominatimUrl()==null||properties.nominatimUrl().isBlank()?null:RestClient.builder()
            .baseUrl(properties.nominatimUrl()).requestFactory(factory).defaultHeader("User-Agent","SmartTracker/1.0 reverse-geocoder").build();
    }
    @Override public boolean enabled(){return nominatim!=null||mapbox.enabled();}
    @Override public Optional<String> reverse(double lat,double lon){
        if(nominatim==null)return mapbox.reverse(lat,lon);
        try{
            String json=nominatim.get().uri(uri->uri.path("/reverse").queryParam("format","jsonv2")
                .queryParam("lat",lat).queryParam("lon",lon).queryParam("zoom",18).queryParam("addressdetails",0)
                .queryParam("accept-language","en").build()).retrieve().body(String.class);
            JsonNode body=json==null?null:new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            String label=body==null?"":body.path("display_name").asText("").trim();
            return label.isBlank()?Optional.empty():Optional.of(label.length()>300?label.substring(0,300):label);
        }catch(RuntimeException | java.io.IOException unavailable){
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("Private reverse geocoder unavailable: {}",unavailable.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
