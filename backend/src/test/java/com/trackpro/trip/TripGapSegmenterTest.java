package com.trackpro.trip;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class TripGapSegmenterTest {
    private static final Instant T0=Instant.parse("2026-11-20T08:00:00Z");
    private static TripGapSegmenter.Point at(int minute,double lat,double speed){return new TripGapSegmenter.Point(T0.plusSeconds(minute*60L),lat,3.4,speed);}

    @Test void recoversABufferedJourneyAndEndsItAtTheLastMovement(){
        var segmenter=new TripGapSegmenter(new TripGapSegmenter.State());
        for(int minute=0;minute<=10;minute++)segmenter.accept(at(minute,6.50+minute*0.004,40),List.of());
        for(int minute=11;minute<=27;minute++)segmenter.accept(at(minute,6.54,0),List.of());
        var trips=segmenter.drain();
        assertEquals(1,trips.size());
        assertEquals(T0,trips.get(0).from());
        assertEquals(T0.plusSeconds(600),trips.get(0).to());
        assertTrue(trips.get(0).meters()>4000);
    }

    @Test void existingTripsSplitTheReplaySoNothingIsDuplicated(){
        var segmenter=new TripGapSegmenter(new TripGapSegmenter.State());
        var live=List.of(new TripGapSegmenter.Covered(T0.plusSeconds(300),T0.plusSeconds(900)));
        for(int minute=0;minute<=20;minute++)segmenter.accept(at(minute,6.50+minute*0.004,40),live);
        segmenter.finishQuietTail(T0.plusSeconds(3600*2));
        for(var trip:segmenter.drain()){
            assertTrue(trip.to().isBefore(T0.plusSeconds(300))||trip.from().isAfter(T0.plusSeconds(900)),"recovered trip overlaps a live trip: "+trip);
        }
    }

    @Test void stationaryJitterIsNotATrip(){
        var segmenter=new TripGapSegmenter(new TripGapSegmenter.State());
        for(int minute=0;minute<=40;minute++)segmenter.accept(at(minute,6.5,minute%7==0?6:0),List.of());
        segmenter.finishQuietTail(T0.plusSeconds(3600*3));
        assertTrue(segmenter.drain().isEmpty());
    }

    @Test void checkpointSurvivesARestart(){
        var mapper=new ObjectMapper();var state=new TripGapSegmenter.State();
        var segmenter=new TripGapSegmenter(state);
        for(int minute=0;minute<=5;minute++)segmenter.accept(at(minute,6.50+minute*0.004,40),List.of());
        var resumed=new TripGapSegmenter(TripGapSegmenter.decode(TripGapSegmenter.encode(segmenter.state(),mapper),mapper));
        for(int minute=6;minute<=10;minute++)resumed.accept(at(minute,6.50+minute*0.004,40),List.of());
        for(int minute=11;minute<=27;minute++)resumed.accept(at(minute,6.54,0),List.of());
        var trips=resumed.drain();
        assertEquals(1,trips.size());assertEquals(T0,trips.get(0).from());
    }
}
