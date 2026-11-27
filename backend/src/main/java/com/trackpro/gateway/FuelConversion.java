package com.trackpro.gateway;

import com.fasterxml.jackson.databind.JsonNode;

/** Physical units are explicit. Missing, invalid or uncalibrated signals never become zero litres. */
public final class FuelConversion {
    private FuelConversion(){}
    public record Result(Double percent,Double liters,Double raw,String state){}
    public static Result convert(JsonNode attributes,String key,String unit,double scale,double offset,Double capacity,JsonNode curve){
        Double reported=GatewayPositionMapper.number(attributes,key);
        if(reported==null)return new Result(null,null,null,"SIGNAL_MISSING");
        if(key.matches("(?i)fuel|fuel1|fuelLevel|fuel_level")&&hasBleTag(attributes))return new Result(null,null,reported,"AMBIGUOUS_BLE_SIGNAL");
        double value=reported*scale+offset;
        if(!Double.isFinite(value)||value<0)return new Result(null,null,reported,"INVALID_SIGNAL");
        if("percent".equals(unit)){
            if(value>100)return new Result(null,null,reported,"INVALID_SIGNAL");
            return new Result(value,capacity!=null&&capacity>0?value*capacity/100:null,reported,capacity!=null&&capacity>0?"READY":"CAPACITY_REQUIRED");
        }
        Double liters=null;
        if("liters".equals(unit))liters=value;
        else if("raw".equals(unit)){
            if(curve==null||!curve.isArray()||curve.size()<2)return new Result(null,null,reported,"CALIBRATION_REQUIRED");
            double lastRaw=-1,lastLiters=-1;
            for(JsonNode point:curve){
                Double x=GatewayPositionMapper.number(point,"level"),y=GatewayPositionMapper.number(point,"liters");
                if(x==null||y==null||x<=lastRaw||y<lastLiters||x<0||y<0)return new Result(null,null,reported,"INVALID_CALIBRATION");
                lastRaw=x;lastLiters=y;
            }
            if(value<curve.get(0).get("level").asDouble()||value>lastRaw)return new Result(null,null,reported,"OUTSIDE_CALIBRATION");
            for(int i=1;i<curve.size();i++){
                var lo=curve.get(i-1);var hi=curve.get(i);
                if(value<=hi.get("level").asDouble()){
                    double fraction=(value-lo.get("level").asDouble())/(hi.get("level").asDouble()-lo.get("level").asDouble());
                    liters=lo.get("liters").asDouble()+fraction*(hi.get("liters").asDouble()-lo.get("liters").asDouble());break;
                }
            }
        }
        if(liters==null)return new Result(null,null,reported,"INVALID_UNIT");
        if(capacity!=null&&capacity>0&&liters>capacity)return new Result(null,null,reported,"ABOVE_CAPACITY");
        return new Result(capacity!=null&&capacity>0?liters*100/capacity:null,liters,reported,"READY");
    }
    private static boolean hasBleTag(JsonNode attributes){for(int i=1;i<=4;i++)if(attributes.hasNonNull("tag"+i+"Id"))return true;return false;}
}
