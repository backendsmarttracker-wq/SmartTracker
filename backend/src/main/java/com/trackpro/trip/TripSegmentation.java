package com.trackpro.trip;

import java.time.Duration;

/** Shared motion and stop policy for live journeys and historical gap recovery. */
public final class TripSegmentation {
    private TripSegmentation(){}
    public static final double MOVING_KPH=5;
    /** A stop of five minutes or more ends a journey (the industry-standard minimum parking time). */
    public static final Duration STOP=Duration.ofMinutes(5);
    /** A reporting gap longer than this splits buffered history into separate journeys. */
    public static final Duration GAP=Duration.ofMinutes(10);
    public static final Duration CAP=Duration.ofHours(12);
}
