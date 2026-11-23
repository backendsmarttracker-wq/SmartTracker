package com.trackpro.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Server-side reverse geocoding through a private Nominatim or a server-held Mapbox token. */
@ConfigurationProperties(prefix = "trackpro.geocode")
public record GeocodeProperties(
        String mapboxToken,
        String mapboxUrl,
        Double requestsPerSecond,
        Integer burst,
        Duration connectTimeout,
        Duration readTimeout,
        Duration cacheTtl,
        String nominatimUrl
) {
    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public GeocodeProperties {}
    public GeocodeProperties(String token,String url,Double rate,Integer burst,Duration connect,Duration read,Duration ttl){this(token,url,rate,burst,connect,read,ttl,null);}
    public boolean providerEnabled(){return mapboxToken!=null&&!mapboxToken.isBlank();}
    public String url(){return mapboxUrl==null||mapboxUrl.isBlank()?"https://api.mapbox.com":mapboxUrl;}
    public double rate(){return requestsPerSecond==null||requestsPerSecond<=0?5:requestsPerSecond;}
    public int capacity(){return burst==null||burst<1?10:burst;}
    public Duration connect(){return connectTimeout==null?Duration.ofSeconds(2):connectTimeout;}
    public Duration read(){return readTimeout==null?Duration.ofSeconds(3):readTimeout;}
    public Duration ttl(){return cacheTtl==null?Duration.ofDays(30):cacheTtl;}
    /** Never print the credential. */
    @Override public String toString(){return "GeocodeProperties[providerEnabled="+providerEnabled()+"]";}
}
