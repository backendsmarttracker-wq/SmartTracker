package com.trackpro.telemetry;

import com.trackpro.security.TokenHasher;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** Source-independent fix identity during intake overlap; hardware incident/ignition changes remain distinct. */
public final class PositionIdentity {
    private PositionIdentity(){}
    public static String key(DeviceFrame frame){
        if(frame.eventTime()==null||frame.latitude()==null||frame.longitude()==null||Boolean.FALSE.equals(frame.gpsFix()))return null;
        return TokenHasher.sha256Hex(frame.imei()+"|"+frame.eventTime().truncatedTo(ChronoUnit.MILLIS)+"|"+
            Math.round(frame.latitude()*1_000_000)+"|"+Math.round(frame.longitude()*1_000_000)+"|"+
            Objects.toString(frame.ignition(),"")+"|"+Objects.toString(frame.alarm(),"")+"|"+Objects.toString(frame.powerCut(),""));
    }
}
