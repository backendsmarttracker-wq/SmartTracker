package com.trackpro.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GatewayPositionMapperTest {
    private final ObjectMapper mapper=new ObjectMapper();
    private GatewayHistoryReader.Position position(boolean valid,String attributes) throws Exception {
        var time=Instant.parse("2026-11-27T10:00:00Z");
        return new GatewayHistoryReader.Position(10,2,"123456789012345","teltonika",time.plusSeconds(3600),time,valid,6d,3d,10d,10d,90d,4d,mapper.readTree(attributes));
    }
    @Test void preservesFixTimeAndUnitsAndSensorEvidence() throws Exception {
        var p=position(true,"{\"power\":12.8,\"odometer\":12000,\"fuelLevel\":50,\"ignition\":true,\"rpm\":1700}");
        var f=GatewayPositionMapper.frame(p,p.uniqueId(),mapper);
        assertEquals(p.fixTime(),f.eventTime());assertEquals(18.52,f.speedKph(),0.0001);assertEquals(12800,f.voltageMv());assertEquals(12000L,f.odometerM());
        assertNull(f.fuelLevelPct());assertTrue(mapper.readTree(f.rawPayload()).path("attributes").has("rpm"));
    }
    @Test void invalidOrApproximateFixDoesNotPlotAsGps() throws Exception {
        for(var p:new GatewayHistoryReader.Position[]{position(false,"{}"),position(true,"{\"approximate\":true}")}){
            var f=GatewayPositionMapper.frame(p,p.uniqueId(),mapper);assertNull(f.latitude());assertNull(f.speedKph());assertFalse(f.gpsFix());
        }
    }
}
