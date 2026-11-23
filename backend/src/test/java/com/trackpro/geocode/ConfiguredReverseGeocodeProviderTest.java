package com.trackpro.geocode;

import com.sun.net.httpserver.HttpServer;
import com.trackpro.config.GeocodeProperties;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ConfiguredReverseGeocodeProviderTest {
    @Test void regionalGeocoderConfigurationBindsAtApplicationStartup(){
        var source=new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(Map.of(
            "trackpro.geocode.nominatim-url","http://smarttracker-nominatim:8080",
            "trackpro.geocode.requests-per-second","5"));
        var properties=new org.springframework.boot.context.properties.bind.Binder(source).bind("trackpro.geocode",
            org.springframework.boot.context.properties.bind.Bindable.of(GeocodeProperties.class)).get();
        assertEquals("http://smarttracker-nominatim:8080",properties.nominatimUrl());assertEquals(5d,properties.rate());
        assertFalse(properties.providerEnabled());
    }
    @Test void privateNominatimResolvesAnAddressWithoutMapbox() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var queries=new ArrayList<String>();
        server.createContext("/reverse",exchange->{
            queries.add(exchange.getRequestURI().getQuery());
            byte[] body="{\"display_name\":\"Victoria Island, Lagos, Nigeria\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();
        });
        server.start();
        try {
            var mapbox=mock(MapboxReverseGeocodeProvider.class);
            var properties=new GeocodeProperties(null,null,null,null,java.time.Duration.ofSeconds(30),java.time.Duration.ofSeconds(30),null,"http://127.0.0.1:"+server.getAddress().getPort());
            var provider=new ConfiguredReverseGeocodeProvider(properties,mapbox);
            assertTrue(provider.enabled());assertEquals("Victoria Island, Lagos, Nigeria",provider.reverse(6.43,3.42).orElseThrow());
            assertTrue(queries.get(0).contains("lat=6.43"));assertTrue(queries.get(0).contains("lon=3.42"));
            verifyNoInteractions(mapbox);
        } finally {server.stop(0);}
    }
    @Test void unconfiguredNominatimUsesTheExistingMapboxProvider(){
        var mapbox=mock(MapboxReverseGeocodeProvider.class);
        when(mapbox.enabled()).thenReturn(true);when(mapbox.reverse(1,2)).thenReturn(Optional.of("Street"));
        var provider=new ConfiguredReverseGeocodeProvider(new GeocodeProperties(null,null,null,null,null,null,null),mapbox);
        assertTrue(provider.enabled());assertEquals("Street",provider.reverse(1,2).orElseThrow());
    }
    @Test void reportLocationsAreSharedAndCoordinatesRemainTheFallback(){
        var geocode=mock(ReverseGeocodeService.class);
        when(geocode.reverse(6.5,3.3)).thenReturn(Optional.of(new ReverseGeocodeService.Result("Lagos, Nigeria",6.5,3.3)));
        when(geocode.reverse(1,2)).thenReturn(Optional.empty());
        var a=new HashMap<String,Object>(Map.of("latitude",6.5,"longitude",3.3));
        var b=new HashMap<String,Object>(a);var c=new HashMap<String,Object>(Map.of("latitude",1d,"longitude",2d));
        new ReportLocationService(geocode).enrich(List.of(a,b,c));
        assertEquals("Lagos, Nigeria",a.get("location"));assertEquals(a.get("location"),b.get("location"));
        assertEquals("1.000000, 2.000000",c.get("location"));verify(geocode,times(1)).reverse(6.5,3.3);
    }
}
