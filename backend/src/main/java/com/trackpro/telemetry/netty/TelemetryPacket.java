package com.trackpro.telemetry.netty;
import com.trackpro.telemetry.DeviceFrame;
import java.util.List;

/** The protocol acknowledgement travels with its records and is sent only after persistence commits. */
public record TelemetryPacket(List<DeviceFrame> frames,byte[] acknowledgement) {
    public TelemetryPacket {
        frames=List.copyOf(frames);acknowledgement=acknowledgement.clone();
        if(frames.isEmpty()||frames.size()>100||acknowledgement.length>32)throw new IllegalArgumentException("Invalid telemetry packet");
    }
    @Override public byte[] acknowledgement(){return acknowledgement.clone();}
}
