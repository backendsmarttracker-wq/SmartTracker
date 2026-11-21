package com.trackpro.service;

import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Trips between geofences slice one per-device sample list instead of querying per trip. */
class TrackingReportSliceTest {
    static TrackingReportService.Sample at(int second){return new TrackingReportService.Sample(UUID.randomUUID(),null,Instant.ofEpochSecond(second),Instant.ofEpochSecond(second),1d,1d,0d,true,null,true);}
    @Test void sliceUsesHalfOpenTripWindow(){
        var samples=List.of(at(10),at(20),at(20),at(30),at(40));
        assertEquals(List.of(samples.get(1),samples.get(2),samples.get(3)),TrackingReportService.slice(samples,Instant.ofEpochSecond(20),Instant.ofEpochSecond(40)));
        assertEquals(samples,TrackingReportService.slice(samples,Instant.ofEpochSecond(0),Instant.ofEpochSecond(41)));
        assertTrue(TrackingReportService.slice(samples,Instant.ofEpochSecond(41),Instant.ofEpochSecond(50)).isEmpty());
        assertTrue(TrackingReportService.slice(samples,Instant.ofEpochSecond(25),Instant.ofEpochSecond(25)).isEmpty());
        assertTrue(TrackingReportService.slice(List.of(),Instant.ofEpochSecond(0),Instant.ofEpochSecond(10)).isEmpty());
    }
}
