package com.trackpro.video;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Snapshot source clock interpretation once, before a timed downlink is persisted. */
@Service
public final class VideoCommandClock {
    private final RecorderClock clock;
    public VideoCommandClock(RecorderClock clock){this.clock=clock;}
    public ObjectNode prepare(UUID device,JsonNode arguments){
        ObjectNode result=arguments!=null&&arguments.isObject()?((ObjectNode)arguments).deepCopy():com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        result.remove("_clock");var snapshot=clock.snapshot(device);ObjectNode metadata=result.putObject("_clock");metadata.put("timezone",snapshot.timezone()).put("offsetMillis",snapshot.offsetMillis()).put("confirmed",snapshot.confirmed());
        for(String field:new String[]{"startTime","endTime","seekTime"})if(result.hasNonNull(field)&&!result.path(field).asText().isBlank()){
            String value=result.path(field).asText();Instant platform;
            try{platform=Instant.parse(value);}catch(java.time.format.DateTimeParseException naive){platform=snapshot.corrected(LocalDateTime.parse(value).atZone(snapshot.zone()).toInstant());}
            metadata.put(field,platform.toString());result.put(field,snapshot.cameraLocal(platform));
        }
        return result;
    }
    public static RecorderClock.Snapshot stored(JsonNode arguments,ZoneId fallback){
        JsonNode node=arguments.path("_clock");
        if(!node.isObject())return new RecorderClock.Snapshot(fallback.getId(),0,false);
        String timezone=ZoneId.of(node.path("timezone").asText(fallback.getId())).getId();long offset=node.path("offsetMillis").asLong();
        if(Math.abs(offset)>14*3600000L)throw new IllegalArgumentException("Stored clock offset is invalid");
        return new RecorderClock.Snapshot(timezone,offset,node.path("confirmed").asBoolean());
    }
    public static Instant platformTime(JsonNode arguments,String field,ZoneId fallback){
        String trusted=arguments.path("_clock").path(field).asText();if(!trusted.isBlank())return Instant.parse(trusted);
        String value=arguments.path(field).asText();if(value.isBlank())return null;
        try{return Instant.parse(value);}catch(java.time.format.DateTimeParseException naive){var snapshot=stored(arguments,fallback);return snapshot.corrected(LocalDateTime.parse(value).atZone(snapshot.zone()).toInstant());}
    }
    public String cameraLocal(UUID device,Instant platform){return clock.snapshot(device).cameraLocal(platform);}
}
