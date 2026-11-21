package com.trackpro.geofence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.operation.valid.IsValidOp;

/** One coordinate convention for storage, validation and alert evaluation: GeoJSON longitude/latitude. */
public final class GeofenceGeometry {
    private static final GeometryFactory FACTORY = new GeometryFactory(new PrecisionModel(), 4326);
    private GeofenceGeometry() {}

    public static Polygon polygon(ObjectMapper mapper, String json) {
        try {
            JsonNode root = mapper.readTree(json);
            if (root == null || !"Polygon".equalsIgnoreCase(root.path("type").asText()))
                throw new IllegalArgumentException("Choose a polygon outline.");
            JsonNode coordinates = root.path("coordinates");
            if (!coordinates.isArray() || coordinates.isEmpty()) throw new IllegalArgumentException("Draw at least 3 vertices.");
            // Accept the historical flat ring, then always save standard GeoJSON.
            JsonNode rings = coordinates.get(0).isArray() && coordinates.get(0).get(0) != null
                    && coordinates.get(0).get(0).isNumber() ? mapper.createArrayNode().add(coordinates) : coordinates;
            if (rings.size() > 100) throw new IllegalArgumentException("Too many polygon rings.");
            LinearRing shell = ring(rings.get(0));
            LinearRing[] holes = new LinearRing[rings.size() - 1];
            for (int i = 1; i < rings.size(); i++) holes[i - 1] = ring(rings.get(i));
            Polygon polygon = FACTORY.createPolygon(shell, holes);
            var validity = new IsValidOp(polygon);
            if (!validity.isValid() || polygon.getArea() == 0)
                throw new IllegalArgumentException("The outline crosses itself or has no area. Adjust its vertices.");
            return polygon;
        } catch (IllegalArgumentException ex) { throw ex; }
        catch (Exception ex) { throw new IllegalArgumentException("Invalid polygon geometry."); }
    }

    private static LinearRing ring(JsonNode points) {
        if (points == null || !points.isArray() || points.size() < 3 || points.size() > 2000)
            throw new IllegalArgumentException("A ring needs 3 to 2000 vertices.");
        var coordinates = new ArrayList<Coordinate>();
        for (var point : points) {
            if (!point.isArray() || point.size() != 2 || !point.get(0).isNumber() || !point.get(1).isNumber())
                throw new IllegalArgumentException("Vertices must be longitude/latitude pairs.");
            double lng = point.get(0).asDouble(), lat = point.get(1).asDouble();
            if (!Double.isFinite(lng) || !Double.isFinite(lat) || Math.abs(lng) > 180 || Math.abs(lat) > 90)
                throw new IllegalArgumentException("Coordinates must be within latitude/longitude bounds.");
            coordinates.add(new Coordinate(lng, lat));
        }
        if (!coordinates.get(0).equals2D(coordinates.get(coordinates.size() - 1))) coordinates.add(coordinates.get(0).copy());
        if (coordinates.stream().distinct().count() < 3) throw new IllegalArgumentException("Draw at least 3 distinct vertices.");
        return FACTORY.createLinearRing(coordinates.toArray(Coordinate[]::new));
    }

    public static String json(ObjectMapper mapper, Polygon polygon) {
        var rings = mapper.createArrayNode();
        for (int i = -1; i < polygon.getNumInteriorRing(); i++) {
            var ring = rings.addArray();
            for (var c : (i < 0 ? polygon.getExteriorRing() : polygon.getInteriorRingN(i)).getCoordinates())
                ring.addArray().add(c.x).add(c.y);
        }
        return mapper.createObjectNode().put("type", "Polygon").set("coordinates", rings).toString();
    }

    public static boolean covers(ObjectMapper mapper, String json, double lat, double lng) {
        return polygon(mapper, json).covers(FACTORY.createPoint(new Coordinate(lng, lat)));
    }
}
