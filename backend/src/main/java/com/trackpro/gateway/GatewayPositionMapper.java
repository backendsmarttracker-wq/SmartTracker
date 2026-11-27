package com.trackpro.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.telemetry.DeviceFrame;
import com.trackpro.telemetry.HardwareSignals;
import java.time.Instant;

public final class GatewayPositionMapper {
    private GatewayPositionMapper(){}
    public static DeviceFrame frame(GatewayHistoryReader.Position p,String imei,ObjectMapper mapper){
        JsonNode a=p.attributes();
        var raw=mapper.createObjectNode();raw.put("gateway","traccar");raw.put("positionId",p.id());
        raw.put("protocol",p.protocol());raw.put("serverTime",p.serverTime().toString());raw.set("attributes",a);
        // Gateway decoders normalize dilution values; e.g. Teltonika IO182 is already divided by 10 upstream.
        // DOP is dimensionless and must never be substituted for horizontal accuracy in metres.
        Double hdop=number(a,"hdop"),pdop=number(a,"pdop");
        boolean dilutionOk=(hdop==null||hdop>0&&hdop<=10)&&(pdop==null||pdop>0&&pdop<=15);
        boolean positioned=p.valid()&&dilutionOk&&!Boolean.TRUE.equals(bool(a,"approximate"));
        Double voltage=number(a,"power");Double odometer=number(a,"odometer");
        if(odometer==null)odometer=number(a,"obdOdometer");
        return DeviceFrame.builder().imei(imei).eventTime(p.fixTime())
            .latitude(positioned?p.latitude():null).longitude(positioned?p.longitude():null).gpsFix(positioned)
            .altitudeM(positioned?p.altitude():null).speedKph(positioned&&p.speed()!=null?p.speed()*1.852:null)
            .headingDeg(positioned?p.course():null).accuracyM(positioned?p.accuracy():null)
            .ignition(bool(a,"ignition")).satellites(integer(a,"sat"))
            .voltageMv(voltage!=null&&voltage>=0&&voltage<=100?Integer.valueOf((int)Math.round(voltage*1000)):null)
            .gsmSignal(integer(a,"rssi")).odometerM(odometer!=null&&odometer>=0&&odometer<Long.MAX_VALUE?odometer.longValue():null)
            .powerCut(HardwareSignals.powerCut(a)).alarm(HardwareSignals.alarm(a)).rawPayload(raw.toString()).build();
    }
    public static Double number(JsonNode attributes,String key){
        JsonNode n=attributes.get(key);return n!=null&&n.isNumber()&&Double.isFinite(n.asDouble())?n.asDouble():null;
    }
    public static Boolean bool(JsonNode attributes,String key){JsonNode n=attributes.get(key);return n!=null&&n.isBoolean()?n.asBoolean():null;}
    public static Integer integer(JsonNode attributes,String key){Double n=number(attributes,key);return n!=null&&n>=0&&n<=Integer.MAX_VALUE&&n==Math.floor(n)?n.intValue():null;}
}
