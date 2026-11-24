package com.trackpro.dto.alert;

import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.alert.dto.AlertRuleConditions;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request/response shapes for /api/v1/alert-rules (see the shared alert-rules contract). */
public final class AlertRuleDtos {
    private AlertRuleDtos() {}

    public record AlertRuleInput(
            UUID organisationId,
            @NotBlank(message = "name is required") @Size(max = 120, message = "name must be at most 120 characters") String name,
            @NotBlank(message = "type is required") @Size(max = 64, message = "type is not a known alert type") String type,
            @NotNull(message = "enabled is required") Boolean enabled,
            JsonNode conditions,
            @Size(max = 1000, message = "vehicleIds may list at most 1000 vehicles") List<@NotNull(message = "vehicleIds must not contain null") UUID> vehicleIds,
            Boolean notifyWeb,
            Boolean notifyEmail,
            @Size(max = 10, message = "emails may list at most 10 recipients")
            List<@NotBlank(message = "emails must not contain blank entries") @Email(message = "emails must contain valid email addresses") @Size(max = 320, message = "emails entries must be at most 320 characters") String> emails,
            @Min(value = 0, message = "cooldownMinutes must be between 0 and 1440") @Max(value = 1440, message = "cooldownMinutes must be between 0 and 1440") Integer cooldownMinutes
    ) {}

    public record EnabledInput(@NotNull(message = "enabled is required") Boolean enabled) {}

    public record AlertRuleDto(
            UUID id, UUID organisationId, String organisationName, String name, String type, boolean enabled,
            AlertRuleConditions conditions, List<UUID> vehicleIds, boolean notifyWeb, boolean notifyEmail,
            List<String> emails, int cooldownMinutes, Instant createdAt, Instant updatedAt) {}

    public record AlertRuleTypeDto(String type, String label, String category, String severity,
                                   List<String> conditionFields, AlertRuleConditions defaults, String description) {}
}
