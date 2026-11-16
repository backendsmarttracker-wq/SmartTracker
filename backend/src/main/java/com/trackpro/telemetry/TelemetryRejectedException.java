package com.trackpro.telemetry;

/** A single record that can never be stored; retransmitting it cannot succeed. The reason is a short stable code. */
public class TelemetryRejectedException extends IllegalArgumentException {
    private final String reason;
    public TelemetryRejectedException(String reason,String message){super(message);this.reason=reason;}
    public String reason(){return reason;}
}
