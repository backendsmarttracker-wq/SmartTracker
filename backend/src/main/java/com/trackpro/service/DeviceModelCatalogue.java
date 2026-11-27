package com.trackpro.service;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
@Service
public class DeviceModelCatalogue {
    private final JsonNode models;
    public DeviceModelCatalogue(ObjectMapper mapper)throws IOException{
        try(var stream=new ClassPathResource("device-models.json").getInputStream()){models=mapper.readTree(stream).path("models");}
        if(!models.isArray()||models.size()<1000)throw new IllegalStateException("Hardware catalogue is incomplete");
    }
    public JsonNode models(){return models;}
}
