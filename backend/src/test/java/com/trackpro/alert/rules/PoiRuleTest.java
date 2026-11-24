package com.trackpro.alert.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.AlertRuleCache;
import com.trackpro.model.*;
import com.trackpro.telemetry.DeviceFrame;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Place arrival/departure and zone exit use durable state, a 25 m exit margin and ignore positions without a fix. */
class PoiRuleTest {
    private final Map<String, Boolean> state = new HashMap<>();
    private final OrganisationEntity account = new OrganisationEntity();
    private final DeviceEntity device = new DeviceEntity();
    private final AlertRuleContext context = mock(AlertRuleContext.class);
    private final AlertRuleCache cache = mock(AlertRuleCache.class);

    PoiRuleTest() {
        account.setId(UUID.randomUUID()); device.setId(UUID.randomUUID()); device.setImei("123456789012345"); device.setOrganisation(account);
        when(context.cache()).thenReturn(cache);
        when(cache.getPlaceInside(any(), any())).thenAnswer(call -> Optional.ofNullable(state.get("p" + call.getArgument(0))));
        doAnswer(call -> state.put("p" + call.getArgument(0), call.getArgument(2))).when(cache).setPlaceInside(any(), any(), anyBoolean());
        when(cache.getGeofenceInside(any(), any())).thenAnswer(call -> Optional.ofNullable(state.get("g" + call.getArgument(0))));
        doAnswer(call -> state.put("g" + call.getArgument(0), call.getArgument(2))).when(cache).setGeofenceInside(any(), any(), anyBoolean());
    }

    private static DeviceFrame at(double metresNorth) {
        return DeviceFrame.builder().eventTime(Instant.now()).latitude(6.5 + metresNorth / 111_195.0).longitude(3.4).gpsFix(true).satellites(9).build();
    }

    private PlaceEntity place(double radius) {
        var place = new PlaceEntity(); org.springframework.test.util.ReflectionTestUtils.setField(place, "id", UUID.randomUUID());
        place.setName("Depot"); place.setLatitude(6.5); place.setLongitude(3.4); place.setRadiusM(radius); place.setOrganisationId(account.getId());
        when(context.activePlacesForOrg(account.getId())).thenReturn(List.of(place));
        return place;
    }

    private List<AlertType> types(List<AlertEvent> events) { return events.stream().map(AlertEvent::alertType).toList(); }

    @Test
    void arrivalAndDepartureWithExitHysteresis() {
        var place = place(100);
        var rule = new PoiRule();
        assertThat(rule.evaluate(at(500), null, device, context)).isEmpty(); // first sample only records state
        var arrived = rule.evaluate(at(50), null, device, context);
        assertThat(types(arrived)).containsExactly(AlertType.POI_ENTER);
        assertThat(arrived.get(0).relatedPlaceId()).isEqualTo(place.getId());
        assertThat(arrived.get(0).message()).contains("Depot");
        assertThat(rule.evaluate(at(115), null, device, context)).as("inside the 25 m exit margin").isEmpty();
        assertThat(types(rule.evaluate(at(130), null, device, context))).containsExactly(AlertType.POI_EXIT);
        assertThat(rule.evaluate(at(110), null, device, context)).as("entry is exact, 110 m is outside").isEmpty();
    }

    @Test
    void positionsWithoutAFixAndZeroRadiusPlaces() {
        place(0); // no radius: 100 m default
        var rule = new PoiRule();
        rule.evaluate(at(500), null, device, context);
        var noFix = DeviceFrame.builder().eventTime(Instant.now()).latitude(6.5).longitude(3.4).gpsFix(false).build();
        assertThat(rule.evaluate(noFix, null, device, context)).isEmpty();
        var nullIsland = DeviceFrame.builder().eventTime(Instant.now()).latitude(0.0).longitude(0.0).build();
        assertThat(rule.evaluate(nullIsland, null, device, context)).isEmpty();
        assertThat(types(rule.evaluate(at(90), null, device, context))).containsExactly(AlertType.POI_ENTER);
    }

    @Test
    void geofenceCircleAndPolygonExitWaitForTheMargin() {
        var circle = new GeofenceEntity(); circle.setId(UUID.randomUUID()); circle.setName("Yard"); circle.setGeofenceType(GeofenceEntity.GeofenceType.CIRCLE);
        circle.setCenterLat(6.5); circle.setCenterLng(3.4); circle.setRadiusM(100.0); circle.setSeverity(GeofenceEntity.GeofenceSeverity.LOW);
        when(context.activeGeofencesForOrg(account.getId())).thenReturn(List.of(circle));
        var rule = new GeofenceRule(new ObjectMapper());
        rule.evaluate(at(500), null, device, context);
        assertThat(types(rule.evaluate(at(20), null, device, context))).containsExactly(AlertType.GEOFENCE_ENTER);
        var noFix = DeviceFrame.builder().eventTime(Instant.now()).latitude(6.6).longitude(3.4).gpsFix(false).build();
        assertThat(rule.evaluate(noFix, null, device, context)).as("no-fix positions never exit").isEmpty();
        assertThat(rule.evaluate(at(115), null, device, context)).isEmpty();
        assertThat(types(rule.evaluate(at(130), null, device, context))).containsExactly(AlertType.GEOFENCE_EXIT);

        // Polygon spanning 6.5..6.501 north; exit only beyond ~25 m of its northern edge.
        state.clear();
        var polygon = new GeofenceEntity(); polygon.setId(UUID.randomUUID()); polygon.setName("Field"); polygon.setGeofenceType(GeofenceEntity.GeofenceType.POLYGON);
        polygon.setSeverity(GeofenceEntity.GeofenceSeverity.LOW);
        polygon.setGeometryJson("{\"type\":\"Polygon\",\"coordinates\":[[[3.399,6.499],[3.401,6.499],[3.401,6.501],[3.399,6.501],[3.399,6.499]]]}");
        when(context.activeGeofencesForOrg(account.getId())).thenReturn(List.of(polygon));
        rule.evaluate(at(-500), null, device, context);
        assertThat(types(rule.evaluate(at(0), null, device, context))).containsExactly(AlertType.GEOFENCE_ENTER);
        double edge = 0.001 * 111_195.0;
        assertThat(rule.evaluate(at(edge + 15), null, device, context)).isEmpty();
        assertThat(types(rule.evaluate(at(edge + 40), null, device, context))).containsExactly(AlertType.GEOFENCE_EXIT);
    }
}
