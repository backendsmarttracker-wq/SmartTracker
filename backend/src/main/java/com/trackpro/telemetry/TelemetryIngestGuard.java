package com.trackpro.telemetry;
import com.trackpro.model.DeviceEntity;
import jakarta.persistence.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** Serializes one tracker across workers/nodes; identical timestamped samples are idempotent. */
@Service
public class TelemetryIngestGuard {
    @PersistenceContext private EntityManager entities;
    @org.springframework.beans.factory.annotation.Value("${trackpro.telemetry.max-future-seconds:300}") private long maximumFutureSeconds=300;
    @Transactional(propagation=Propagation.MANDATORY)
    public String begin(DeviceEntity device,DeviceFrame frame){
        for(Double value:new Double[]{frame.latitude(),frame.longitude(),frame.altitudeM(),frame.speedKph(),frame.headingDeg(),frame.accuracyM(),frame.fuelLevelPct()})
            if(value!=null&&!Double.isFinite(value))throw new TelemetryRejectedException("NON_FINITE_MEASUREMENT","Telemetry measurements must be finite");
        if((frame.latitude()==null)!=(frame.longitude()==null)||frame.latitude()!=null&&(Math.abs(frame.latitude())>90||Math.abs(frame.longitude())>180))throw new TelemetryRejectedException("INVALID_COORDINATES","Invalid GPS coordinates");
        if(frame.rawPayload()!=null&&frame.rawPayload().length()>65536)throw new TelemetryRejectedException("PAYLOAD_TOO_LARGE","Telemetry payload is too large");
        if(maximumFutureSeconds<0||maximumFutureSeconds>86400)throw new IllegalStateException("Invalid telemetry clock-skew setting");
        if(frame.eventTime()!=null&&frame.eventTime().isAfter(java.time.Instant.now().plusSeconds(maximumFutureSeconds)))throw new TelemetryRejectedException("CLOCK_AHEAD","Tracker clock is too far ahead");
        entities.refresh(device,LockModeType.PESSIMISTIC_WRITE);
        // Without a device timestamp there is no reliable identity; do not collapse separate observations.
        return frame.eventTime()==null?null:com.trackpro.security.TokenHasher.sha256Hex(frame.toString());
    }
}
