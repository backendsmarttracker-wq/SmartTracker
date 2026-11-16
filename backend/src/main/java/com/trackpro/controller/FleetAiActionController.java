package com.trackpro.controller;

import com.trackpro.ai.FleetAiActionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/api/fleet-ai/actions", "/api/v1/assistant/actions"})
public class FleetAiActionController {
    private final FleetAiActionService actions;

    public FleetAiActionController(FleetAiActionService actions) { this.actions = actions; }

    @PostMapping("/propose")
    public FleetAiActionService.ActionResponse propose(@Valid @RequestBody ActionRequest request) {
        try(var selected=com.trackpro.ai.AiTenantScope.select(request.organisationIds())){return actions.propose(request.action(),request.parameters(),request.recommendation());}
    }

    @PostMapping("/{id}/confirm")
    public FleetAiActionService.ActionResponse confirm(@PathVariable UUID id,@RequestBody(required=false) ScopeRequest request) { try(var selected=com.trackpro.ai.AiTenantScope.select(request==null?null:request.organisationIds())){return actions.confirm(id);} }

    @PostMapping("/{id}/cancel")
    public FleetAiActionService.ActionResponse cancel(@PathVariable UUID id,@RequestBody(required=false) ScopeRequest request) { try(var selected=com.trackpro.ai.AiTenantScope.select(request==null?null:request.organisationIds())){return actions.cancel(id);} }

    public record ActionRequest(@NotBlank @Size(max = 80) String action, Map<String, String> parameters,
                                @Size(max = 1000) String recommendation,@Size(max=100) java.util.List<UUID> organisationIds) {
        public ActionRequest(String action,Map<String,String> parameters,String recommendation){this(action,parameters,recommendation,null);}
    }
    public record ScopeRequest(@Size(max=100) java.util.List<UUID> organisationIds) {}
}
