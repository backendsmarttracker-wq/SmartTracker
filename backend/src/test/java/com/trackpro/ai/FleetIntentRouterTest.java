package com.trackpro.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.DeviceEntity;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FleetIntentRouterTest {
    private FleetIntentRouter router;
    private FleetToolRegistry.FleetScope scope;

    @BeforeEach
    void setUp() {
        router = new FleetIntentRouter(new ObjectMapper(), 0.80);
        router.load();
        DeviceEntity truck = new DeviceEntity();
        truck.setName("Truck 12");
        truck.setVehiclePlate("LAG-123-AA");
        scope = new FleetToolRegistry.FleetScope(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), "Test", List.of(truck));
    }

    @Test
    void recognizesVehicleAndDateEntities() {
        var route = router.route("How much fuel did Truck 12 consume yesterday?", scope, null);
        assertThat(route.intents()).extracting(FleetIntentRouter.IntentScore::intent).contains("fuel_consumption");
        assertThat(route.entities()).containsEntry("vehicle", "Truck 12").containsEntry("dateRange", "yesterday");
    }

    @Test
    void recognizesMultiIntentAndFollowUpVehicle() {
        var multi = router.route("Where is Truck 12 and how much fuel does Truck 12 have?", scope, null);
        assertThat(multi.intents()).extracting(FleetIntentRouter.IntentScore::intent)
                .contains("vehicle_location", "fuel_level");
        var context = new FleetIntentRouter.ConversationContext("Truck 12", null, "vehicle_location", Instant.now());
        var followUp = router.route("How much fuel does it have?", scope, context);
        assertThat(followUp.entities()).containsEntry("vehicle", "Truck 12");
        assertThat(followUp.intents()).extracting(FleetIntentRouter.IntentScore::intent).contains("fuel_level");
    }

    @Test
    void leavesUnknownQuestionForFallback() {
        assertThat(router.route("Write a board-level risk analysis using several data sources", scope, null).known()).isFalse();
        assertThat(router.variationCount()).isGreaterThanOrEqualTo(100);
    }
}
