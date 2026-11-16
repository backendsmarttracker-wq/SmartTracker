package com.trackpro.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FleetAiInsightsServiceTest {
    @org.junit.jupiter.api.BeforeEach void authenticate(){var principal=new com.trackpro.security.TrackProUserPrincipal(java.util.UUID.randomUUID(),"test@example.test","",true,java.util.List.of("ADMIN"));org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    @org.junit.jupiter.api.AfterEach void clear(){org.springframework.security.core.context.SecurityContextHolder.clearContext();}
    @Test void cachedInsightsRespectChangedModulePermissions(){
        var tools=org.mockito.Mockito.mock(FleetToolRegistry.class);var engine=org.mockito.Mockito.mock(com.trackpro.ai.insight.FleetInsightEngine.class);var repository=org.mockito.Mockito.mock(com.trackpro.ai.insight.FleetInsightRepository.class);var access=org.mockito.Mockito.mock(com.trackpro.service.WorkspaceAccessService.class);var id=java.util.UUID.randomUUID();var scope=new FleetToolRegistry.FleetScope(id,null,"Test",java.util.List.of());org.mockito.Mockito.when(tools.currentScope()).thenReturn(scope);
        var fuel=new com.trackpro.ai.insight.FleetInsight();fuel.setCategory("FUEL");fuel.setSeverity("HIGH");fuel.setLastObservedAt(java.time.Instant.now());var tracking=new com.trackpro.ai.insight.FleetInsight();tracking.setCategory("TRACKING");tracking.setSeverity("LOW");tracking.setLastObservedAt(java.time.Instant.now());var visibility=org.mockito.Mockito.mock(InsightVisibility.class);org.mockito.Mockito.when(visibility.scope(null)).thenReturn(new com.trackpro.security.DeviceScope.Selection(id,false,false,java.util.Set.of()));org.mockito.Mockito.when(repository.canonical(org.mockito.ArgumentMatchers.anyBoolean(),org.mockito.ArgumentMatchers.anyCollection(),org.mockito.ArgumentMatchers.anyBoolean(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenReturn(java.util.List.of(fuel,tracking));org.mockito.Mockito.when(visibility.visible(java.util.List.of(fuel,tracking),null)).thenReturn(java.util.List.of(fuel,tracking));
        var service=new FleetAiInsightsService(tools,engine,repository,new com.fasterxml.jackson.databind.ObjectMapper(),30,visibility);org.springframework.test.util.ReflectionTestUtils.setField(service,"access",access);
        org.mockito.Mockito.when(access.snapshot(id)).thenReturn(java.util.Optional.of(new com.trackpro.service.WorkspaceAccessService.Snapshot(id,"test@example.test",java.util.List.of("ADMIN"),0,java.util.Map.of("control","READ","fuel","NONE"))));assertThat(service.dashboard(null,null,null,null,12).topInsights()).hasSize(1);
        org.mockito.Mockito.when(access.snapshot(id)).thenReturn(java.util.Optional.of(new com.trackpro.service.WorkspaceAccessService.Snapshot(id,"test@example.test",java.util.List.of("ADMIN"),0,java.util.Map.of("control","READ","fuel","READ"))));assertThat(service.dashboard(null,null,null,null,12).topInsights()).hasSize(2);
        fuel.setStatus("RESOLVED");fuel.setUpdatedAt(java.time.Instant.now());
        assertThat(service.dashboard(null,null,null,null,12).topInsights()).hasSize(1);
    }
    @Test void insightDetailRequiresTheInsightsAccountInCurrentScopeNotJustAVisibleVehicle(){
        var tools=org.mockito.Mockito.mock(FleetToolRegistry.class);var repository=org.mockito.Mockito.mock(com.trackpro.ai.insight.FleetInsightRepository.class);var access=org.mockito.Mockito.mock(com.trackpro.service.WorkspaceAccessService.class);var visibility=org.mockito.Mockito.mock(InsightVisibility.class);
        java.util.UUID actor=java.util.UUID.randomUUID(),previousOwner=java.util.UUID.randomUUID(),currentOwner=java.util.UUID.randomUUID();
        org.mockito.Mockito.when(tools.currentScope()).thenReturn(new FleetToolRegistry.FleetScope(actor,currentOwner,"Test",java.util.List.of()));
        org.mockito.Mockito.when(visibility.scope(org.mockito.ArgumentMatchers.any())).thenReturn(new com.trackpro.security.DeviceScope.Selection(actor,false,false,java.util.Set.of(currentOwner)));
        org.mockito.Mockito.when(visibility.visible(org.mockito.ArgumentMatchers.anyList(),org.mockito.ArgumentMatchers.any())).thenAnswer(call->call.getArgument(0));
        org.mockito.Mockito.when(access.snapshot(actor)).thenReturn(java.util.Optional.of(new com.trackpro.service.WorkspaceAccessService.Snapshot(actor,"test@example.test",java.util.List.of("ADMIN"),0,java.util.Map.of("control","READ"))));
        var old=new com.trackpro.ai.insight.FleetInsight();old.setOrganisationId(previousOwner);old.setCategory("TRACKING");old.setSeverity("LOW");old.setStatus("ACTIVE");old.setLastObservedAt(java.time.Instant.now());old.setEntityId(java.util.UUID.randomUUID());
        var current=new com.trackpro.ai.insight.FleetInsight();current.setOrganisationId(currentOwner);current.setCategory("TRACKING");current.setSeverity("LOW");current.setStatus("ACTIVE");current.setLastObservedAt(java.time.Instant.now());current.setEntityId(old.getEntityId());
        java.util.UUID oldId=java.util.UUID.randomUUID(),currentId=java.util.UUID.randomUUID();
        org.mockito.Mockito.when(repository.findById(oldId)).thenReturn(java.util.Optional.of(old));org.mockito.Mockito.when(repository.findById(currentId)).thenReturn(java.util.Optional.of(current));
        var service=new FleetAiInsightsService(tools,org.mockito.Mockito.mock(com.trackpro.ai.insight.FleetInsightEngine.class),repository,new com.fasterxml.jackson.databind.ObjectMapper(),30,visibility);org.springframework.test.util.ReflectionTestUtils.setField(service,"access",access);
        org.assertj.core.api.Assertions.assertThatThrownBy(()->service.detail(oldId)).isInstanceOf(com.trackpro.exception.NotFoundException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(()->service.acknowledge(oldId)).isInstanceOf(com.trackpro.exception.NotFoundException.class);
        assertThat(service.detail(currentId)).isNotNull();
    }
    @Test
    void healthScoreUsesPublishedSeverityWeights() {
        var summary = new FleetAiInsightsService.SeveritySummary(1, 2, 3, 4, 8);

        assertThat(FleetAiInsightsService.healthScore(summary)).isEqualTo(56);
    }

    @Test
    void healthScoreIsClampedToValidRange() {
        assertThat(FleetAiInsightsService.healthScore(
                new FleetAiInsightsService.SeveritySummary(20, 0, 0, 0, 0))).isZero();
        assertThat(FleetAiInsightsService.healthScore(
                new FleetAiInsightsService.SeveritySummary(0, 0, 0, 0, 100))).isEqualTo(100);
    }
}
