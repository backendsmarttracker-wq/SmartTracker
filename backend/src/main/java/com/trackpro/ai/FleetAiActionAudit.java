package com.trackpro.ai;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "fleet_ai_action_audits")
public class FleetAiActionAudit {
    @Id @UuidGenerator private UUID id;
    @Column(nullable = false) private UUID requestId;
    @Column(nullable = false) private UUID userId;
    private UUID organisationId;
    @Column(nullable = false, length = 80) private String action;
    @Column(nullable = false, length = 40) private String safetyLevel;
    @Column(nullable = false, columnDefinition = "TEXT") private String parametersJson;
    @Column(columnDefinition = "TEXT") private String recommendation;
    @Column(nullable = false, length = 24) private String status;
    @Column(columnDefinition = "TEXT") private String executionResult;
    @Column(nullable = false) private Instant createdAt = Instant.now();
    private Instant confirmedAt;
    private Instant executedAt;

    public UUID getId() { return id; }
    public UUID getRequestId() { return requestId; }
    public void setRequestId(UUID requestId) { this.requestId = requestId; }
    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public UUID getOrganisationId() { return organisationId; }
    public void setOrganisationId(UUID organisationId) { this.organisationId = organisationId; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getSafetyLevel() { return safetyLevel; }
    public void setSafetyLevel(String safetyLevel) { this.safetyLevel = safetyLevel; }
    public String getParametersJson() { return parametersJson; }
    public void setParametersJson(String parametersJson) { this.parametersJson = parametersJson; }
    public String getRecommendation() { return recommendation; }
    public void setRecommendation(String recommendation) { this.recommendation = recommendation; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getExecutionResult() { return executionResult; }
    public void setExecutionResult(String executionResult) { this.executionResult = executionResult; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public void setConfirmedAt(Instant confirmedAt) { this.confirmedAt = confirmedAt; }
    public Instant getExecutedAt() { return executedAt; }
    public void setExecutedAt(Instant executedAt) { this.executedAt = executedAt; }
}
