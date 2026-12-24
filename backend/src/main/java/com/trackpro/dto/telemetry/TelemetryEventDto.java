package com.trackpro.dto.telemetry;

import java.time.Instant;
import java.util.UUID;

public record TelemetryEventDto(
        UUID id,
        UUID deviceId,
        String imei,
        Instant eventTime,
        Instant receivedAt,
        Double latitude,
        Double longitude,
        Double altitudeM,
        Double speedKph,
        Double headingDeg,
        Double accuracyM,
        Integer satellites,
        Boolean ignition,
        Integer voltageMv,
        Integer gsmSignal,
        Long odometerM,
        Instant positionTime,
        Instant lastCommunicationAt,
        Boolean powerCut,
        Boolean lowInternalBattery
) {
    public TelemetryEventDto(UUID id,UUID deviceId,String imei,Instant eventTime,Instant receivedAt,Double latitude,Double longitude,
            Double altitudeM,Double speedKph,Double headingDeg,Double accuracyM,Integer satellites,Boolean ignition,Integer voltageMv,Integer gsmSignal,Long odometerM,Instant positionTime,Instant lastCommunicationAt){
        this(id,deviceId,imei,eventTime,receivedAt,latitude,longitude,altitudeM,speedKph,headingDeg,accuracyM,satellites,ignition,voltageMv,gsmSignal,odometerM,positionTime,lastCommunicationAt,null,null);
    }
    public TelemetryEventDto(UUID id,UUID deviceId,String imei,Instant eventTime,Instant receivedAt,Double latitude,Double longitude,
            Double altitudeM,Double speedKph,Double headingDeg,Double accuracyM,Integer satellites,Boolean ignition,Integer voltageMv,Integer gsmSignal,Long odometerM,Instant positionTime){
        this(id,deviceId,imei,eventTime,receivedAt,latitude,longitude,altitudeM,speedKph,headingDeg,accuracyM,satellites,ignition,voltageMv,gsmSignal,odometerM,positionTime,receivedAt);
    }
    public TelemetryEventDto(UUID id,UUID deviceId,String imei,Instant eventTime,Instant receivedAt,Double latitude,Double longitude,
            Double altitudeM,Double speedKph,Double headingDeg,Double accuracyM,Integer satellites,Boolean ignition,Integer voltageMv,Integer gsmSignal,Long odometerM){
        this(id,deviceId,imei,eventTime,receivedAt,latitude,longitude,altitudeM,speedKph,headingDeg,accuracyM,satellites,ignition,voltageMv,gsmSignal,odometerM,latitude!=null&&longitude!=null?eventTime:null,receivedAt);
    }
}
