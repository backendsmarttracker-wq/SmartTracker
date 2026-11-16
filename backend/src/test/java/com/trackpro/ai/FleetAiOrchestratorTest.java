package com.trackpro.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.security.TrackProUserPrincipal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class FleetAiOrchestratorTest {
    @AfterEach
    void clearSecurity() { SecurityContextHolder.clearContext(); }

    @Test
    void deterministicIntentDoesNotInvokeProvider() {
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        var principal = new TrackProUserPrincipal(userId, "user@example.com", "", true, List.of("USER"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        AiProvider provider = mock(AiProvider.class);
        FleetToolRegistry tools = mock(FleetToolRegistry.class);
        FleetFaqService faqs = mock(FleetFaqService.class);
        FleetIntentRouter router = mock(FleetIntentRouter.class);
        FleetResponseFormatter formatter = mock(FleetResponseFormatter.class);
        FleetResponseCache cache = new FleetResponseCache(30);
        FleetAiActionService actions = mock(FleetAiActionService.class);
        FleetAiInsightsService insights = mock(FleetAiInsightsService.class);
        var scope = new FleetToolRegistry.FleetScope(userId, orgId, "User", List.of());
        var route = new FleetIntentRouter.Route(
                List.of(new FleetIntentRouter.IntentScore("vehicle_location", 0.98)),
                Map.of("vehicle", "Truck 12", "dateRange", "today"), false, 1);
        var toolResult = new FleetToolRegistry.ToolResult("get_vehicle_summary", "{\"vehicleName\":\"Truck 12\"}");
        when(faqs.match(anyString())).thenReturn(Optional.empty());
        when(tools.currentScope()).thenReturn(scope);
        when(router.route(anyString(), any(), any())).thenReturn(route);
        when(tools.execute(anyString(), any(), any())).thenReturn(toolResult);
        when(formatter.format(anyString(), any(), any())).thenReturn("Truck 12 is currently stopped.");
        FleetAiOrchestrator orchestrator = new FleetAiOrchestrator(provider, tools, faqs, router, formatter,
                cache, new ObjectMapper(), actions, insights, 1, 5, 5, 6);

        FleetAiOrchestrator.PreparedChat prepared = orchestrator.prepare("Where is Truck 12?", List.of());

        assertThat(prepared.routeType()).isEqualTo("INTENT_TOOL");
        assertThat(prepared.directResponse()).contains("Truck 12");
        verify(provider, never()).streamChat(any(), any());
    }
}
