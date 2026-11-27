package com.trackpro.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FuelConversionTest {
    private final ObjectMapper mapper=new ObjectMapper();
    @Test void canPercentNeedsCapacityForLitresButKeepsGenuineZero() throws Exception {
        var a=mapper.readTree("{\"fuelLevel\":0}");
        var noCapacity=FuelConversion.convert(a,"fuelLevel","percent",1,0,null,null);
        assertEquals(0d,noCapacity.percent());assertNull(noCapacity.liters());assertEquals("CAPACITY_REQUIRED",noCapacity.state());
        var ready=FuelConversion.convert(a,"fuelLevel","percent",1,0,100d,null);
        assertEquals(0d,ready.liters());assertEquals("READY",ready.state());
    }
    @Test void rawRequiresRealCalibrationAndDoesNotClampFaults() throws Exception {
        var a=mapper.readTree("{\"adc1\":150}");var curve=mapper.readTree("[{\"level\":100,\"liters\":0},{\"level\":200,\"liters\":100}]");
        assertNull(FuelConversion.convert(a,"adc1","raw",1,0,100d,null).liters());
        assertEquals(50d,FuelConversion.convert(a,"adc1","raw",1,0,100d,curve).liters());
        assertEquals("OUTSIDE_CALIBRATION",FuelConversion.convert(a,"adc1","raw",2,0,100d,curve).state());
        assertEquals("SIGNAL_MISSING",FuelConversion.convert(a,"adc2","raw",1,0,100d,curve).state());
    }
    @Test void refusesContaminatedBleFuelAndInvalidUnits() throws Exception {
        var a=mapper.readTree("{\"tag1Id\":\"probe\",\"fuel1\":3800,\"tag1Raw\":50,\"fuelLevel\":120}");
        assertEquals("AMBIGUOUS_BLE_SIGNAL",FuelConversion.convert(a,"fuel1","liters",1,0,5000d,null).state());
        assertEquals(50d,FuelConversion.convert(a,"tag1Raw","liters",1,0,100d,null).liters());
        assertEquals("INVALID_SIGNAL",FuelConversion.convert(mapper.readTree("{\"fuelLevel\":120}"),"fuelLevel","percent",1,0,100d,null).state());
        assertEquals("ABOVE_CAPACITY",FuelConversion.convert(a,"tag1Raw","liters",10,0,100d,null).state());
    }
}
