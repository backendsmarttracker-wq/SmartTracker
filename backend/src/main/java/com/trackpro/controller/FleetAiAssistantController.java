package com.trackpro.controller;

import com.trackpro.ai.FleetAiOrchestrator;
import com.trackpro.ai.FleetAiInsightsService;
import com.trackpro.ai.FleetAiCapabilityCatalog;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@RequestMapping({"/api/v1/assistant", "/api/fleet-ai"})
public class FleetAiAssistantController {
    private final FleetAiOrchestrator assistant;
    private final FleetAiInsightsService insights;
    private final FleetAiCapabilityCatalog capabilities;

    @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.demo.DemoAiBudget demoBudget;

    public FleetAiAssistantController(FleetAiOrchestrator assistant, FleetAiInsightsService insights,
            FleetAiCapabilityCatalog capabilities) {
        this.assistant = assistant;
        this.insights = insights;
        this.capabilities = capabilities;
    }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> chat(@Valid @RequestBody ChatRequest request) {
        if(demoBudget!=null)demoBudget.consume(com.trackpro.security.CurrentUser.userId());
        FleetAiOrchestrator.PreparedChat prepared;
        try(var selected=com.trackpro.ai.AiTenantScope.select(request.organisationIds())){prepared=assistant.prepare(request.message(),request.history());}
        StreamingResponseBody stream = output -> assistant.stream(prepared, output);
        return ResponseEntity.ok()
                .header("Cache-Control", "no-cache, no-transform")
                .header("X-Accel-Buffering", "no")
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .body(stream);
    }

    @GetMapping("/health")
    public FleetAiOrchestrator.Health health() { return assistant.health(); }

    @GetMapping("/suggestions")
    public List<String> suggestions() { return assistant.suggestions(); }

    @GetMapping("/insights")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','TENANT_ADMIN','FLEET_MANAGER')")
    public FleetAiInsightsService.Dashboard insights(
            @RequestParam(required = false) String severity,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID vehicleId,
            @RequestParam(defaultValue = "20") int limit,@RequestParam(required=false) List<UUID> organisationId) {
        try(var selected=com.trackpro.ai.AiTenantScope.select(organisationId)){return insights.dashboard(severity,category,status,vehicleId,limit);}
    }

    @GetMapping("/insights/{id}")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','FLEET_MANAGER')")
    public FleetAiInsightsService.InsightDto insight(@PathVariable UUID id) { return insights.detail(id); }

    @PostMapping("/insights/{id}/acknowledge")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','FLEET_MANAGER')")
    public FleetAiInsightsService.InsightDto acknowledge(@PathVariable UUID id) { return insights.acknowledge(id); }

    @GetMapping("/insights-admin-health")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public Object insightHealth() { return insights.health(); }

    @GetMapping("/capabilities")
    public List<FleetAiCapabilityCatalog.ToolMetadata> capabilities() { return capabilities.all(); }

    public record ChatRequest(
            @NotBlank @Size(max = 2000) String message,
            @Size(max = 6) List<FleetAiOrchestrator.ChatTurn> history,@Size(max=100) List<UUID> organisationIds) {
        public ChatRequest(String message,List<FleetAiOrchestrator.ChatTurn> history){this(message,history,null);}
    }
}
