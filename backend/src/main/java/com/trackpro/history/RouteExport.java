package com.trackpro.history;

import com.trackpro.repository.PlaybackSample;
import java.io.IOException;
import java.io.Writer;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/** Route downloads: every recorded fix as CSV, the trip list as CSV, GPX 1.1 and KML 2.2 (Google Earth). */
public final class RouteExport {
    private RouteExport() {}

    /** What a download describes; {@code addresses} maps {@link #addressKey} to a label where one is known. */
    public record Context(String vehicle, Instant from, Instant to, ZoneId zone, List<PlaybackSample> samples,
            RouteAnalysis.Result analysis, Map<String, String> addresses, boolean truncated) {
        public String address(double latitude, double longitude) {
            return addresses == null ? null : addresses.get(addressKey(latitude, longitude));
        }
    }

    public static String addressKey(double latitude, double longitude) {
        return String.format(Locale.ROOT, "%.4f,%.4f", latitude, longitude);
    }

    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);

    // ---------------------------------------------------------------- CSV

    public static void pointsCsv(Context context, Writer out) throws IOException {
        out.write('﻿');
        out.write("time_utc,local_time,latitude,longitude,speed_kph,heading_deg,ignition,odometer_km,battery_v,trip,state\r\n");
        var trips = context.analysis().trips();
        int trip = 0;
        var samples = context.samples();
        for (int i = 0; i < samples.size(); i++) {
            var s = samples.get(i);
            while (trip < trips.size() && trips.get(trip).endIndex() < i) trip++;
            boolean inTrip = trip < trips.size() && trips.get(trip).startIndex() <= i;
            out.write(s.eventTime().toString());
            out.write(',');
            out.write(LOCAL.format(s.eventTime().atZone(context.zone())));
            out.write(',');
            out.write(number(s.latitude(), 6));
            out.write(',');
            out.write(number(s.longitude(), 6));
            out.write(',');
            out.write(number(RouteAnalysis.speed(s), 1));
            out.write(',');
            out.write(s.headingDeg() == null || !Double.isFinite(s.headingDeg()) ? "" : number(s.headingDeg(), 0));
            out.write(',');
            out.write(s.ignition() == null ? "" : s.ignition() ? "on" : "off");
            out.write(',');
            out.write(s.odometerM() == null || s.odometerM() <= 0 ? "" : number(s.odometerM() / 1000d, 3));
            out.write(',');
            out.write(s.voltageMv() == null ? "" : number(s.voltageMv() / 1000d, 2));
            out.write(',');
            out.write(inTrip ? String.valueOf(trips.get(trip).number()) : "");
            out.write(',');
            out.write(RouteAnalysis.moving(s) ? "moving" : Boolean.FALSE.equals(s.ignition()) ? "stopped" : "idle");
            out.write("\r\n");
        }
    }

    public static void tripsCsv(Context context, Writer out) throws IOException {
        out.write('﻿');
        out.write("trip,start_local,end_local,start_address,end_address,start_latitude,start_longitude,end_latitude,end_longitude,"
                + "distance_km,duration_min,driving_min,idle_min,stopped_min,max_speed_kph,avg_speed_kph,start_odometer_km,end_odometer_km\r\n");
        for (var t : context.analysis().trips()) {
            out.write(String.join(",",
                    String.valueOf(t.number()),
                    LOCAL.format(t.start().atZone(context.zone())),
                    LOCAL.format(t.end().atZone(context.zone())),
                    text(context.address(t.startLatitude(), t.startLongitude())),
                    text(context.address(t.endLatitude(), t.endLongitude())),
                    number(t.startLatitude(), 6), number(t.startLongitude(), 6),
                    number(t.endLatitude(), 6), number(t.endLongitude(), 6),
                    number(t.distanceM() / 1000d, 2),
                    number(t.durationSeconds() / 60d, 1), number(t.movingSeconds() / 60d, 1),
                    number(t.idleSeconds() / 60d, 1), number(t.stoppedSeconds() / 60d, 1),
                    number(t.maxSpeedKph(), 0), number(t.averageSpeedKph(), 0),
                    t.startOdometerM() == null ? "" : number(t.startOdometerM() / 1000d, 1),
                    t.endOdometerM() == null ? "" : number(t.endOdometerM() / 1000d, 1)));
            out.write("\r\n");
        }
    }

    /** Text cells are quoted, and spreadsheet formulas are neutralised. */
    static String text(String value) {
        if (value == null) return "";
        String cell = value.replace("\r", " ").replace("\n", " ");
        if (!cell.isEmpty() && "=+-@\t".indexOf(cell.charAt(0)) >= 0) cell = "'" + cell;
        return "\"" + cell.replace("\"", "\"\"") + "\"";
    }

    static String number(double value, int decimals) {
        if (!Double.isFinite(value)) return "";
        return String.format(Locale.ROOT, "%." + decimals + "f", value);
    }

    // ---------------------------------------------------------------- GPX

    public static void gpx(Context context, Writer out) throws IOException {
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        out.write("<gpx version=\"1.1\" creator=\"SmartTracker\" xmlns=\"http://www.topografix.com/GPX/1/1\""
                + " xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v2\""
                + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\""
                + " xsi:schemaLocation=\"http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd\">\n");
        out.write("  <metadata><name>" + xml(context.vehicle()) + "</name><desc>" + xml(period(context))
                + (context.truncated() ? " (first " + PlaybackReader.SCAN_LIMIT + " positions)" : "") + "</desc><time>"
                + Instant.now().toString() + "</time></metadata>\n");
        var samples = context.samples();
        for (var stop : context.analysis().stops()) {
            if (stop.kind() == RouteAnalysis.StopKind.GAP) continue;
            out.write("  <wpt lat=\"" + number(stop.latitude(), 6) + "\" lon=\"" + number(stop.longitude(), 6) + "\"><time>"
                    + stop.start() + "</time><name>" + xml(stopLabel(stop)) + "</name><desc>"
                    + xml(LOCAL.format(stop.start().atZone(context.zone())) + " - " + duration(stop.durationSeconds())
                    + optional(context.address(stop.latitude(), stop.longitude())))
                    + "</desc><type>" + stop.kind().name().toLowerCase(Locale.ROOT) + "</type></wpt>\n");
        }
        var trips = context.analysis().trips();
        if (trips.isEmpty()) {
            if (!samples.isEmpty()) track(out, context.vehicle(), null, samples, 0, samples.size() - 1);
        } else {
            for (var t : trips) track(out, "Trip " + t.number() + " - " + LOCAL.format(t.start().atZone(context.zone())),
                    duration(t.durationSeconds()) + ", " + number(t.distanceM() / 1000d, 2) + " km", samples, t.startIndex(), t.endIndex());
        }
        out.write("</gpx>\n");
    }

    private static void track(Writer out, String name, String description, List<PlaybackSample> samples, int start, int end) throws IOException {
        out.write("  <trk><name>" + xml(name) + "</name>" + (description == null ? "" : "<desc>" + xml(description) + "</desc>") + "\n");
        for (int[] part : segments(samples, start, end)) {
            out.write("    <trkseg>\n");
            for (int i = part[0]; i <= part[1]; i++) {
                var s = samples.get(i);
                out.write("      <trkpt lat=\"" + number(s.latitude(), 6) + "\" lon=\"" + number(s.longitude(), 6) + "\"><time>"
                        + s.eventTime() + "</time><extensions><gpxtpx:TrackPointExtension><gpxtpx:speed>"
                        + number(RouteAnalysis.speed(s) / 3.6, 2) + "</gpxtpx:speed>"
                        + (s.headingDeg() == null || !Double.isFinite(s.headingDeg()) ? "" : "<gpxtpx:course>" + number(s.headingDeg(), 1) + "</gpxtpx:course>")
                        + "</gpxtpx:TrackPointExtension></extensions></trkpt>\n");
            }
            out.write("    </trkseg>\n");
        }
        out.write("  </trk>\n");
    }

    /** Index ranges of continuous trace between {@code start} and {@code end}: a reporting gap starts a new segment. */
    public static List<int[]> segments(List<PlaybackSample> samples, int start, int end) {
        var result = new ArrayList<int[]>();
        if (start > end || samples.isEmpty()) return result;
        int from = start;
        for (int i = start + 1; i <= end; i++) {
            if (RouteAnalysis.traceBreak(samples.get(i - 1), samples.get(i))) {
                result.add(new int[]{from, i - 1});
                from = i;
            }
        }
        result.add(new int[]{from, end});
        return result;
    }

    // ---------------------------------------------------------------- KML

    private static final String[] BANDS = {"ff3cb371", "ff00c8ff", "ff0080ff", "ff3030e0"}; // aabbggrr: green, amber, orange, red

    /** Speed band used for colouring: 0 up to 40 km/h, 1 up to 80, 2 up to 110, 3 above. */
    public static int band(double speedKph) {
        return speedKph <= 40 ? 0 : speedKph <= 80 ? 1 : speedKph <= 110 ? 2 : 3;
    }

    public static void kml(Context context, Writer out) throws IOException {
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n<Document>\n");
        out.write("  <name>" + xml(context.vehicle() + " - " + period(context)) + "</name>\n");
        if (context.truncated()) out.write("  <description>Only the first " + PlaybackReader.SCAN_LIMIT + " positions of this period are included.</description>\n");
        for (int b = 0; b < BANDS.length; b++)
            out.write("  <Style id=\"speed" + b + "\"><LineStyle><color>" + BANDS[b] + "</color><width>4</width></LineStyle></Style>\n");
        out.write("  <Style id=\"start\"><IconStyle><color>ff3cb371</color><Icon><href>http://maps.google.com/mapfiles/kml/paddle/grn-circle.png</href></Icon></IconStyle></Style>\n");
        out.write("  <Style id=\"end\"><IconStyle><color>ff3030e0</color><Icon><href>http://maps.google.com/mapfiles/kml/paddle/red-square.png</href></Icon></IconStyle></Style>\n");
        out.write("  <Style id=\"stop\"><IconStyle><Icon><href>http://maps.google.com/mapfiles/kml/paddle/P.png</href></Icon></IconStyle></Style>\n");
        out.write("  <Style id=\"idle\"><IconStyle><Icon><href>http://maps.google.com/mapfiles/kml/paddle/ylw-blank.png</href></Icon></IconStyle></Style>\n");
        var samples = context.samples();
        var trips = context.analysis().trips();
        out.write("  <Folder><name>Trips</name>\n");
        if (trips.isEmpty() && samples.size() > 1)
            routePlacemark(out, context.vehicle(), "", samples, 0, samples.size() - 1);
        for (var t : trips) {
            String description = LOCAL.format(t.start().atZone(context.zone())) + " to " + LOCAL.format(t.end().atZone(context.zone()))
                    + "\nDistance " + number(t.distanceM() / 1000d, 2) + " km, " + duration(t.durationSeconds())
                    + "\nMax " + number(t.maxSpeedKph(), 0) + " km/h, average " + number(t.averageSpeedKph(), 0) + " km/h"
                    + "\nIdle " + duration(t.idleSeconds());
            routePlacemark(out, "Trip " + t.number(), description, samples, t.startIndex(), t.endIndex());
        }
        out.write("  </Folder>\n  <Folder><name>Stops</name>\n");
        for (var stop : context.analysis().stops()) {
            if (stop.kind() == RouteAnalysis.StopKind.GAP) continue;
            point(out, stopLabel(stop), stop.kind() == RouteAnalysis.StopKind.IDLE ? "idle" : "stop",
                    LOCAL.format(stop.start().atZone(context.zone())) + " - " + duration(stop.durationSeconds())
                            + optional(context.address(stop.latitude(), stop.longitude())),
                    stop.latitude(), stop.longitude(), stop.start());
        }
        out.write("  </Folder>\n");
        if (!samples.isEmpty()) {
            var first = samples.get(0);
            var last = samples.get(samples.size() - 1);
            point(out, "Start", "start", LOCAL.format(first.eventTime().atZone(context.zone())), first.latitude(), first.longitude(), first.eventTime());
            point(out, "End", "end", LOCAL.format(last.eventTime().atZone(context.zone())), last.latitude(), last.longitude(), last.eventTime());
        }
        out.write("</Document>\n</kml>\n");
    }

    /** One placemark per trip; its line is split at reporting gaps and coloured by speed band. */
    private static void routePlacemark(Writer out, String name, String description, List<PlaybackSample> samples, int start, int end) throws IOException {
        for (int[] part : segments(samples, start, end)) {
            if (part[1] <= part[0]) continue;
            // Runs of one speed band become one LineString; consecutive runs share their boundary point.
            int runStart = part[0];
            int runBand = band(RouteAnalysis.speed(samples.get(part[0])));
            for (int i = part[0] + 1; i <= part[1]; i++) {
                int next = band(RouteAnalysis.speed(samples.get(i)));
                if (next != runBand || i == part[1]) {
                    int runEnd = i;
                    out.write("    <Placemark><name>" + xml(name) + "</name>" + (description.isEmpty() ? "" : "<description>" + xml(description) + "</description>")
                            + "<styleUrl>#speed" + runBand + "</styleUrl><LineString><tessellate>1</tessellate><coordinates>");
                    Function<PlaybackSample, String> coordinate = s -> number(s.longitude(), 6) + "," + number(s.latitude(), 6) + ",0";
                    for (int k = runStart; k <= runEnd; k++) {
                        if (k > runStart) out.write(' ');
                        out.write(coordinate.apply(samples.get(k)));
                    }
                    out.write("</coordinates></LineString></Placemark>\n");
                    runStart = i;
                    runBand = next;
                }
            }
        }
    }

    private static void point(Writer out, String name, String style, String description, double latitude, double longitude, Instant time) throws IOException {
        out.write("    <Placemark><name>" + xml(name) + "</name><description>" + xml(description) + "</description><TimeStamp><when>"
                + time + "</when></TimeStamp><styleUrl>#" + style + "</styleUrl><Point><coordinates>" + number(longitude, 6) + ","
                + number(latitude, 6) + ",0</coordinates></Point></Placemark>\n");
    }

    // ---------------------------------------------------------------- shared

    static String stopLabel(RouteAnalysis.Stop stop) {
        return (stop.kind() == RouteAnalysis.StopKind.IDLE ? "Idle " : "Stop ") + duration(stop.durationSeconds());
    }

    static String period(Context context) {
        DateTimeFormatter format = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH);
        return format.format(context.from().atZone(context.zone())) + " - " + format.format(context.to().atZone(context.zone()))
                + " (" + context.zone().getId() + ")";
    }

    public static String duration(long seconds) {
        long value = Math.max(0, seconds);
        long hours = value / 3600, minutes = (value % 3600) / 60;
        if (hours > 0) return hours + " h " + minutes + " min";
        if (minutes > 0) return minutes + " min";
        return value + " s";
    }

    private static String optional(String address) {
        return address == null || address.isBlank() ? "" : " - " + address;
    }

    /** XML text: markup characters escaped and characters XML 1.0 forbids dropped. */
    public static String xml(String value) {
        if (value == null) return "";
        var out = new StringBuilder(value.length());
        value.codePoints().forEach(c -> {
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&apos;");
                default -> {
                    if (c == 0x9 || c == 0xA || c == 0xD || c >= 0x20 && c <= 0xD7FF || c >= 0xE000 && c <= 0xFFFD || c >= 0x10000 && c <= 0x10FFFF)
                        out.appendCodePoint(c);
                }
            }
        });
        return out.toString();
    }
}
