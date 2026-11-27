package com.trackpro.gateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.config.DashcamStreamingProperties;
import java.util.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
@Service
public class GatewayCommandTransport {
    private final RestClient client;private final JdbcTemplate jdbc;
    public GatewayCommandTransport(DashcamStreamingProperties props,JdbcTemplate jdbc){
        this.jdbc=jdbc;var factory=new SimpleClientHttpRequestFactory();factory.setConnectTimeout(3000);factory.setReadTimeout(5000);
        client=RestClient.builder().messageConverters(list->list.add(0,new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter())).baseUrl(props.baseUrl()).requestFactory(factory).defaultHeaders(h->h.setBasicAuth(props.username()==null?"":props.username(),props.password()==null?"":props.password())).build();
    }
    private long provider(UUID id){return jdbc.queryForObject("SELECT provider_device_id FROM tracking_gateway_devices WHERE device_id=? AND activated_at IS NOT NULL",Long.class,id);}
    public boolean online(UUID id){JsonNode row=client.get().uri("/api/devices/{id}",provider(id)).retrieve().body(JsonNode.class);return row!=null&&"online".equals(row.path("status").asText());}
    public boolean supports(UUID id,String type){JsonNode types=client.get().uri(uri->uri.path("/api/commands/types").queryParam("deviceId",provider(id)).build()).retrieve().body(JsonNode.class);if(types==null||!types.isArray())return false;for(var entry:types)if(type.equals(entry.path("type").asText()))return true;return false;}
    public void send(UUID id,String type,String text){
        if(!supports(id,type)||!online(id))throw new com.trackpro.exception.BadRequestException("This command is not supported by the connected tracker");
        client.post().uri("/api/commands/send").body(Map.of("deviceId",provider(id),"type",type,"attributes",text==null?Map.of():Map.of("data",text))).retrieve().toBodilessEntity();
    }
}
