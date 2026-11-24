package com.trackpro.alert.rules;

import com.trackpro.telemetry.DeviceFrame;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.operation.distance.DistanceOp;

/** Shared zone/place geometry for alert rules. */
final class ZoneMath {
    /** Exit is only declared once the vehicle is this far outside the boundary, so GPS jitter on the edge does not flap. */
    static final double EXIT_HYSTERESIS_M = 25;
    private static final double EARTH_RADIUS_M = 6_371_000;
    private static final GeometryFactory FACTORY = new GeometryFactory();
    private ZoneMath() {}

    /** A position usable for membership: coordinates present, finite, not the null island, and not flagged as no-fix. */
    static boolean validFix(DeviceFrame frame) {
        if (frame == null || frame.latitude() == null || frame.longitude() == null) return false;
        double lat = frame.latitude(), lon = frame.longitude();
        if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return false;
        if (lat == 0 && lon == 0) return false;
        if (Boolean.FALSE.equals(frame.gpsFix())) return false;
        return frame.gpsFix() != null || frame.satellites() == null || frame.satellites() > 0;
    }

    static double haversineM(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return EARTH_RADIUS_M * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    /** Approximate metres from an outside point to the polygon (nearest point in degree space, then great-circle distance). */
    static double distanceOutsideM(Polygon polygon, double lat, double lon) {
        var point = FACTORY.createPoint(new Coordinate(lon, lat));
        Coordinate nearest = DistanceOp.nearestPoints(polygon, point)[0];
        return haversineM(lat, lon, nearest.y, nearest.x);
    }

    /** Circle membership with exit hysteresis: once inside, stay inside until radius + 25 m is exceeded. */
    static boolean insideCircle(double lat, double lon, double centerLat, double centerLon, double radiusM, boolean wasInside) {
        double distance = haversineM(lat, lon, centerLat, centerLon);
        return distance <= radiusM || wasInside && distance <= radiusM + EXIT_HYSTERESIS_M;
    }
}
