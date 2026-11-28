package com.trackpro.history;

import com.trackpro.repository.PlaybackSample;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits a vehicle's recorded positions into trips, stops and idling periods, the way fleet platforms present a day.
 * A trip starts with movement and ends once the vehicle has been stationary for {@link #STOP_SECONDS}, or for
 * {@link #IGNITION_OFF_STOP_SECONDS} with the ignition off, or when reporting stops for longer than
 * {@link #GAP_SECONDS}. Stationary time with the ignition on is idling. Pure and deterministic.
 */
public final class RouteAnalysis {
    public static final double MOVING_KPH = 3;
    public static final double RELOCATION_M = 150;
    public static final long STOP_SECONDS = 300;
    public static final long IGNITION_OFF_STOP_SECONDS = 60;
    public static final long GAP_SECONDS = 600;
    /** Idling inside a trip is listed (and drawn) from this length; shorter waits are traffic. */
    public static final long IDLE_MARKER_SECONDS = 120;
    /** Speed blips while parked: a "trip" shorter than this is not a trip. */
    public static final double MIN_TRIP_M = 100;
    /** Consecutive fixes are joined only when they are this close in time and physically reachable. */
    public static final long TRACE_BREAK_SECONDS = 300;
    public static final double MAX_PLAUSIBLE_KPH = 250;

    public enum StopKind { STOP, IDLE, GAP }

    public record Trip(int number, int startIndex, int endIndex, Instant start, Instant end, double startLatitude,
            double startLongitude, double endLatitude, double endLongitude, double distanceM, long durationSeconds,
            long movingSeconds, long idleSeconds, long stoppedSeconds, double maxSpeedKph, double averageSpeedKph,
            Long startOdometerM, Long endOdometerM) {}

    public record Stop(StopKind kind, int startIndex, int endIndex, Instant start, Instant end, double latitude,
            double longitude, long durationSeconds, boolean withinTrip) {}

    public record Summary(double distanceM, long movingSeconds, long idleSeconds, long stoppedSeconds, double maxSpeedKph,
            double averageSpeedKph, int tripCount, int stopCount) {}

    public record Result(List<Trip> trips, List<Stop> stops, Summary summary) {}

    private RouteAnalysis() {}

    public static double speed(PlaybackSample sample) {
        Double value = sample.speedKph();
        return value != null && Double.isFinite(value) && value >= 0 ? value : 0;
    }

    public static boolean moving(PlaybackSample sample) {
        return speed(sample) > MOVING_KPH;
    }

    public static boolean validFix(PlaybackSample s) {
        return s.latitude() != null && s.longitude() != null && Double.isFinite(s.latitude()) && Double.isFinite(s.longitude())
                && Math.abs(s.latitude()) <= 90 && Math.abs(s.longitude()) <= 180 && !(s.latitude() == 0 && s.longitude() == 0)
                && s.eventTime() != null;
    }

    public static double seconds(PlaybackSample a, PlaybackSample b) {
        return Duration.between(a.eventTime(), b.eventTime()).toMillis() / 1000d;
    }

    /** A line between two fixes is evidence only when they are close in time and the jump is physically possible. */
    public static boolean traceBreak(PlaybackSample a, PlaybackSample b) {
        double seconds = seconds(a, b);
        return seconds <= 0 || seconds > TRACE_BREAK_SECONDS || haversine(a, b) > (MAX_PLAUSIBLE_KPH / 3.6) * seconds;
    }

    /** Distance this step adds: never across a break, and parked GPS drift is not distance. */
    public static double travelled(PlaybackSample a, PlaybackSample b) {
        if (traceBreak(a, b)) return 0;
        double segment = haversine(a, b);
        return Math.max(speed(a), speed(b)) > MOVING_KPH || segment >= RELOCATION_M ? segment : 0;
    }

    public static double haversine(PlaybackSample a, PlaybackSample b) {
        return haversine(a.latitude(), a.longitude(), b.latitude(), b.longitude());
    }

    public static double haversine(double lat1d, double lng1d, double lat2d, double lng2d) {
        double lat1 = Math.toRadians(lat1d), lat2 = Math.toRadians(lat2d);
        double dLat = lat2 - lat1, dLng = Math.toRadians(lng2d - lng1d);
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * 6371000d * Math.asin(Math.sqrt(Math.max(0, Math.min(1, h))));
    }

    /** Samples must be valid fixes in time order. */
    public static Result analyse(List<PlaybackSample> samples) {
        int n = samples.size();
        var ranges = new ArrayList<int[]>();
        int index = 0, previousEnd = -1;
        while (index < n) {
            int first = -1;
            for (int j = index; j < n; j++) if (moving(samples.get(j))) { first = j; break; }
            if (first < 0) break;
            // The departure point is the last stationary fix before movement, when it is part of the same trace.
            int start = first > 0 && first - 1 > previousEnd && !traceBreak(samples.get(first - 1), samples.get(first)) ? first - 1 : first;
            int lastMoving = first, end = -1;
            for (int k = first + 1; k < n; k++) {
                var previous = samples.get(k - 1);
                var current = samples.get(k);
                if (seconds(previous, current) > GAP_SECONDS) { end = k - 1; break; }
                if (moving(current)) { lastMoving = k; continue; }
                double stationary = seconds(samples.get(lastMoving), current);
                if (stationary >= STOP_SECONDS || Boolean.FALSE.equals(current.ignition()) && stationary >= IGNITION_OFF_STOP_SECONDS) {
                    end = lastMoving + 1;
                    break;
                }
            }
            if (end < 0) end = lastMoving + 1 < n && !traceBreak(samples.get(lastMoving), samples.get(lastMoving + 1))
                    && seconds(samples.get(lastMoving), samples.get(lastMoving + 1)) <= GAP_SECONDS ? lastMoving + 1 : lastMoving;
            ranges.add(new int[]{start, end});
            previousEnd = end;
            index = end + 1;
        }

        var trips = new ArrayList<Trip>();
        var stops = new ArrayList<Stop>();
        long movingTotal = 0, idleTotal = 0, stoppedTotal = 0;
        double distanceTotal = 0;
        for (var range : ranges) {
            var trip = trip(samples, range[0], range[1], trips.size() + 1);
            if (trip.distanceM() < MIN_TRIP_M) continue;
            trips.add(trip);
            stops.addAll(idles(samples, range[0], range[1]));
        }
        // Stops between (and around) trips; a long silence that ends somewhere else is a reporting gap, not a stop.
        var spans = new ArrayList<int[]>();
        if (trips.isEmpty()) { if (n > 1) spans.add(new int[]{0, n - 1}); }
        else {
            spans.add(new int[]{0, trips.get(0).startIndex()});
            for (int t = 1; t < trips.size(); t++) spans.add(new int[]{trips.get(t - 1).endIndex(), trips.get(t).startIndex()});
            spans.add(new int[]{trips.get(trips.size() - 1).endIndex(), n - 1});
        }
        for (var span : spans) {
            int from = span[0], to = span[1];
            if (to <= from) continue;
            var a = samples.get(from);
            var b = samples.get(to);
            long duration = Math.max(0, Duration.between(a.eventTime(), b.eventTime()).toSeconds());
            if (duration <= 0) continue;
            StopKind kind = haversine(a, b) > 500 ? StopKind.GAP : idling(samples, from, to) ? StopKind.IDLE : StopKind.STOP;
            stops.add(new Stop(kind, from, to, a.eventTime(), b.eventTime(), a.latitude(), a.longitude(), duration, false));
            if (kind == StopKind.IDLE) idleTotal += duration;
            else if (kind == StopKind.STOP) stoppedTotal += duration;
        }
        stops.sort((x, y) -> x.start().compareTo(y.start()));
        double maxSpeed = 0;
        for (var sample : samples) maxSpeed = Math.max(maxSpeed, speed(sample));
        for (var trip : trips) {
            movingTotal += trip.movingSeconds();
            idleTotal += trip.idleSeconds();
            stoppedTotal += trip.stoppedSeconds();
            distanceTotal += trip.distanceM();
        }
        int stopCount = (int) stops.stream().filter(stop -> stop.kind() == StopKind.STOP && !stop.withinTrip()).count();
        double average = movingTotal > 0 ? distanceTotal / movingTotal * 3.6 : 0;
        return new Result(List.copyOf(trips), List.copyOf(stops),
                new Summary(distanceTotal, movingTotal, idleTotal, stoppedTotal, maxSpeed, average, trips.size(), stopCount));
    }

    private static Trip trip(List<PlaybackSample> samples, int start, int end, int number) {
        double distance = 0, maxSpeed = 0;
        long moving = 0, idle = 0, stopped = 0;
        for (int i = start; i <= end; i++) {
            var current = samples.get(i);
            maxSpeed = Math.max(maxSpeed, speed(current));
            if (i == start) continue;
            var previous = samples.get(i - 1);
            distance += travelled(previous, current);
            double seconds = seconds(previous, current);
            if (seconds <= 0 || seconds > GAP_SECONDS) continue;
            long step = Math.round(seconds);
            if (moving(previous) || moving(current)) moving += step;
            else if (Boolean.FALSE.equals(previous.ignition())) stopped += step;
            else idle += step;
        }
        var a = samples.get(start);
        var b = samples.get(end);
        long duration = Math.max(0, Duration.between(a.eventTime(), b.eventTime()).toSeconds());
        double average = moving > 0 ? distance / moving * 3.6 : 0;
        return new Trip(number, start, end, a.eventTime(), b.eventTime(), a.latitude(), a.longitude(), b.latitude(), b.longitude(),
                distance, duration, moving, idle, stopped, maxSpeed, average, odometer(samples, start, end, true),
                odometer(samples, start, end, false));
    }

    private static Long odometer(List<PlaybackSample> samples, int start, int end, boolean first) {
        for (int i = first ? start : end; first ? i <= end : i >= start; i += first ? 1 : -1) {
            Long value = samples.get(i).odometerM();
            if (value != null && value > 0) return value;
        }
        return null;
    }

    /** Engine-on waits inside a trip that are long enough to list. */
    private static List<Stop> idles(List<PlaybackSample> samples, int start, int end) {
        var result = new ArrayList<Stop>();
        int runStart = -1;
        for (int i = start; i <= end + 1; i++) {
            boolean still = i <= end && !moving(samples.get(i)) && !Boolean.FALSE.equals(samples.get(i).ignition());
            boolean joined = i > start && i <= end && seconds(samples.get(i - 1), samples.get(i)) <= GAP_SECONDS;
            if (runStart >= 0 && (!still || !joined)) {
                int runEnd = still || i > end ? i - 1 : i;
                var a = samples.get(runStart);
                var b = samples.get(runEnd);
                long duration = Math.max(0, Duration.between(a.eventTime(), b.eventTime()).toSeconds());
                if (duration >= IDLE_MARKER_SECONDS && runStart > start && runEnd < end)
                    result.add(new Stop(StopKind.IDLE, runStart, runEnd, a.eventTime(), b.eventTime(), a.latitude(), a.longitude(), duration, true));
                runStart = -1;
            }
            if (still && runStart < 0) runStart = i;
        }
        return result;
    }

    /** A stop counts as idling when every reported ignition state during it was on. */
    private static boolean idling(List<PlaybackSample> samples, int from, int to) {
        boolean known = false;
        for (int i = from; i <= to; i++) {
            Boolean ignition = samples.get(i).ignition();
            if (ignition == null) continue;
            if (!ignition) return false;
            known = true;
        }
        return known;
    }

    /** Index of the last sample at or before {@code time}, or 0. */
    public static int indexAt(List<PlaybackSample> samples, Instant time) {
        int low = 0, high = samples.size() - 1, found = 0;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (!samples.get(mid).eventTime().isAfter(time)) { found = mid; low = mid + 1; } else high = mid - 1;
        }
        return found;
    }
}
