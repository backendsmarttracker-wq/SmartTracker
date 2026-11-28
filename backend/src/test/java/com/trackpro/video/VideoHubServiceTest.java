package com.trackpro.video;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class VideoHubServiceTest {
    @Test void driverScoresExcludeCameraHealthEmergencyAndReviewedFalseAlarms(){
        for(String type:List.of("CAMERA_OBSTRUCTION","VIDEO_SIGNAL_LOSS","STORAGE_FAILURE","SOS","CRASH"))assertFalse(VideoHubService.scorable(Map.of("event_type",type,"severity","CRITICAL")));
        assertFalse(VideoHubService.scorable(Map.of("event_type","PHONE_USE","severity","HIGH","false_positive",true)));
        assertFalse(VideoHubService.scorable(Map.of("event_type","HARSH_BRAKE","severity","HIGH","corroboration","UNCONFIRMED")));
        assertTrue(VideoHubService.scorable(Map.of("event_type","PHONE_USE","severity","HIGH")));
        assertFalse(VideoHubService.scorable(Map.of("event_type","PHONE_USE","severity","HIGH","clock_state","UNKNOWN")));
        assertFalse(VideoHubService.scorable(Map.of("event_type","FORWARD_COLLISION","severity","CRITICAL","corroboration","NOT_CHECKED")));
        assertTrue(VideoHubService.scorable(Map.of("event_type","FORWARD_COLLISION","severity","CRITICAL","corroboration","CONFIRMED")));
    }
    @Test void gpsDistanceRejectsInvalidFixAndImpossibleJump(){
        var first=Map.<String,Object>of("event_time",Instant.parse("2026-11-28T10:00:00Z"),"latitude",6.5,"longitude",3.3,"gps_fix",true,"satellites",7);
        var second=Map.<String,Object>of("event_time",Instant.parse("2026-11-28T10:01:00Z"),"latitude",6.51,"longitude",3.3,"gps_fix",false,"satellites",7);
        assertEquals(0,VideoHubService.distance(List.of(first,second)).acceptedPairs());
        var jump=Map.<String,Object>of("event_time",Instant.parse("2026-11-28T10:00:01Z"),"latitude",16.5,"longitude",3.3,"gps_fix",true,"satellites",7);
        assertEquals(0,VideoHubService.distance(List.of(first,jump)).acceptedPairs());
        assertFalse(VideoHubService.distance(List.of(first)).sufficient());
        var unknown=Map.<String,Object>of("event_time",Instant.parse("2026-11-28T10:01:00Z"),"latitude",6.51,"longitude",3.3);assertEquals(0,VideoHubService.distance(List.of(first,unknown)).acceptedPairs());
        var valid=new HashMap<>(second);valid.put("gps_fix",true);assertEquals(1,VideoHubService.distance(List.of(first,valid)).acceptedPairs());
    }
}
