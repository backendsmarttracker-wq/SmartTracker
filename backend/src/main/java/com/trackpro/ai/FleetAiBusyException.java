package com.trackpro.ai;

public class FleetAiBusyException extends RuntimeException {
    public FleetAiBusyException() {
        super("Fleet AI is currently processing another request. Please try again shortly.");
    }
}
