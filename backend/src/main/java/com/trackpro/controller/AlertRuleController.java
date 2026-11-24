package com.trackpro.controller;

import com.trackpro.dto.alert.AlertRuleDtos.*;
import com.trackpro.service.AlertRuleService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Account alert rules: which alerts are generated, for which vehicles/zones/places, and who is notified. */
@RestController
@RequestMapping("/api/v1/alert-rules")
public class AlertRuleController {
    private final AlertRuleService service;
    public AlertRuleController(AlertRuleService service) { this.service = service; }

    @GetMapping("/types")
    public List<AlertRuleTypeDto> types() { return service.types(); }

    @GetMapping
    public List<AlertRuleDto> list(@RequestParam(required = false) UUID organisationId, @RequestParam(required = false) String type) {
        return service.list(organisationId, type);
    }

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public AlertRuleDto create(@Valid @RequestBody AlertRuleInput input) { return service.create(input); }

    @PutMapping("/{id}")
    public AlertRuleDto update(@PathVariable UUID id, @Valid @RequestBody AlertRuleInput input) { return service.update(id, input); }

    @PatchMapping("/{id}/enabled")
    public AlertRuleDto enabled(@PathVariable UUID id, @Valid @RequestBody EnabledInput input) { return service.setEnabled(id, input.enabled()); }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) { service.delete(id); }
}
