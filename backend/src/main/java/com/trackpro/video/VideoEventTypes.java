package com.trackpro.video;

import com.trackpro.alert.*;
import java.util.*;

/** Unknown protocol bytes are reviewable events, never guessed driver violations. */
public final class VideoEventTypes {
    private VideoEventTypes(){}
    public record Type(String type,String category,AlertSeverity severity,AlertType alert,boolean actionable){}
    public static String protocol(String group,int code,String profile){
        if("ADAS".equals(group))return switch(code){case 1->"FORWARD_COLLISION";case 2->"LANE_DEPARTURE";case 3->"TAILGATING";case 4->"PEDESTRIAN_COLLISION";case 5->"FREQUENT_LANE_CHANGE";case 6->"ROAD_SIGN_OVERRUN";case 7->"OBSTACLE";case 16->"ROAD_SIGN_RECOGNITION";case 17->"ACTIVE_SNAPSHOT";default->"UNKNOWN_ADAS";};
        if("DMS".equals(group))return switch(code){case 1->"DRIVER_FATIGUE";case 2->"PHONE_USE";case 3->"SMOKING";case 4->"DRIVER_DISTRACTION";case 16->"AUTOMATIC_SNAPSHOT";case 17->"DRIVER_CHANGE";case 32->"ALCOHOL_TEST";case 33->"ALCOHOL_TEST_INCOMPLETE";case 34,35->"ALCOHOL_CHECK";default->"METTAX".equals(profile)?switch(code){case 5->"NO_DRIVER";case 6->"HANDS_OFF_WHEEL";case 7->"INFRARED_BLOCKING";case 8->"SEATBELT";case 10->"CAMERA_OBSTRUCTION";case 13->"PHONE_USE";default->"UNKNOWN_DMS";}:"UNKNOWN_DMS";};
        if("BSD".equals(group))return switch(code){case 1->"BSD_REAR_APPROACH";case 2->"BSD_LEFT_APPROACH";case 3->"BSD_RIGHT_APPROACH";default->"UNKNOWN_BSD";};
        return switch(code){case 1->"HARSH_ACCEL";case 2->"HARSH_BRAKE";case 3->"HARSH_CORNERING";default->"UNKNOWN_DRIVING";};
    }
    public static Type of(String raw){
        String value=raw==null?"UNKNOWN":raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+","_");boolean ended=value.endsWith("_END");if(ended)value=value.substring(0,value.length()-4);
        value=switch(value){case "FATIGUE","FATIGUE_DRIVING","DROWSINESS"->"DRIVER_FATIGUE";case "DISTRACTED","DISTRACTION"->"DRIVER_DISTRACTION";case "PHONE_CALL","PHONE_CALLING"->"PHONE_USE";case "TOO_CLOSE"->"TAILGATING";case "SEAT_BELT","NO_SEATBELT"->"SEATBELT";case "CAMERA_BLOCKED","CAMERA_FAILURE","VIDEO_OBSTRUCTION"->"CAMERA_OBSTRUCTION";case "SD_FAILURE","SD_CARD_FAILURE","STORAGE_FAILURE"->"STORAGE_FAILURE";case "PANIC","EMERGENCY"->"SOS";default->value;};
        boolean routine=Set.of("ACTIVE_SNAPSHOT","AUTOMATIC_SNAPSHOT","DRIVER_CHANGE","ROAD_SIGN_RECOGNITION","ALCOHOL_TEST","ALCOHOL_TEST_INCOMPLETE").contains(value),unknown=value.startsWith("UNKNOWN")||value.startsWith("CUSTOM_");
        AlertType alert=switch(value){case "SOS"->AlertType.SOS;case "CRASH","ROLLOVER"->AlertType.CRASH;case "FORWARD_COLLISION"->AlertType.VIDEO_FORWARD_COLLISION;case "LANE_DEPARTURE"->AlertType.VIDEO_LANE_DEPARTURE;case "TAILGATING"->AlertType.VIDEO_TAILGATING;case "PEDESTRIAN_COLLISION"->AlertType.VIDEO_PEDESTRIAN_COLLISION;case "DRIVER_FATIGUE"->AlertType.VIDEO_DRIVER_FATIGUE;case "DRIVER_DISTRACTION"->AlertType.VIDEO_DRIVER_DISTRACTION;case "PHONE_USE"->AlertType.VIDEO_PHONE_USE;case "SMOKING"->AlertType.VIDEO_SMOKING;case "SEATBELT"->AlertType.VIDEO_SEATBELT;case "CAMERA_OBSTRUCTION"->AlertType.VIDEO_CAMERA_OBSTRUCTION;case "VIDEO_SIGNAL_LOSS"->AlertType.VIDEO_SIGNAL_LOSS;case "STORAGE_FAILURE"->AlertType.VIDEO_STORAGE_FAILURE;case "HARSH_ACCEL"->AlertType.HARSH_ACCEL;case "HARSH_BRAKE"->AlertType.HARSH_BRAKE;case "HARSH_CORNERING"->AlertType.HARSH_CORNERING;default->AlertType.DASHCAM_ALERT;};
        var severity=routine||unknown?AlertSeverity.LOW:Set.of("SOS","CRASH","ROLLOVER","FORWARD_COLLISION","PEDESTRIAN_COLLISION").contains(value)?AlertSeverity.CRITICAL:"SMOKING".equals(value)?AlertSeverity.MEDIUM:AlertSeverity.HIGH;
        String category=Set.of("SOS","CRASH","ROLLOVER").contains(value)?"Emergency":Set.of("CAMERA_OBSTRUCTION","VIDEO_SIGNAL_LOSS","STORAGE_FAILURE").contains(value)?"Camera health":value.startsWith("DRIVER_")||Set.of("PHONE_USE","SMOKING","SEATBELT","NO_DRIVER","UNKNOWN_DMS").contains(value)?"DMS":routine?"Capture":"ADAS";
        return new Type(value+(ended?"_END":""),category,severity,alert,!ended&&!routine&&!unknown);
    }
}
