package com.trackpro.model;

import com.trackpro.alert.dto.AlertRuleConditions;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Account-scoped rule that decides whether an alert type is generated and who is notified. */
@Entity
@Table(name = "alert_rules", indexes = @Index(name = "idx_alert_rules_org_type", columnList = "organisation_id,type,enabled"))
public class AlertRuleEntity {
    @Id private UUID id;
    @Column(name = "organisation_id", nullable = false) private UUID organisationId;
    @Column(nullable = false, length = 120) private String name;
    @Column(nullable = false, length = 64) private String type;
    @Column(nullable = false) private boolean enabled = true;
    @JdbcTypeCode(SqlTypes.JSON) @Column(nullable = false) private AlertRuleConditions conditions = AlertRuleConditions.EMPTY;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "vehicle_ids", nullable = false) private List<String> vehicleIds = new ArrayList<>();
    @Column(name = "notify_web", nullable = false) private boolean notifyWeb = true;
    @Column(name = "notify_email", nullable = false) private boolean notifyEmail;
    @JdbcTypeCode(SqlTypes.JSON) @Column(nullable = false) private List<String> emails = new ArrayList<>();
    @Column(name = "cooldown_minutes", nullable = false) private int cooldownMinutes = 10;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    @Column(name = "created_by") private UUID createdBy;

    @PrePersist void created() { if (id == null) id = UUID.randomUUID(); createdAt = updatedAt = Instant.now(); }
    @PreUpdate void updated() { updatedAt = Instant.now(); }

    public UUID getId() { return id; }
    public void setId(UUID value) { id = value; }
    public UUID getOrganisationId() { return organisationId; }
    public void setOrganisationId(UUID value) { organisationId = value; }
    public String getName() { return name; }
    public void setName(String value) { name = value; }
    public String getType() { return type; }
    public void setType(String value) { type = value; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean value) { enabled = value; }
    public AlertRuleConditions getConditions() { return conditions == null ? AlertRuleConditions.EMPTY : conditions; }
    public void setConditions(AlertRuleConditions value) { conditions = value == null ? AlertRuleConditions.EMPTY : value; }
    public List<String> getVehicleIds() { return vehicleIds == null ? List.of() : vehicleIds; }
    public void setVehicleIds(List<String> value) { vehicleIds = value == null ? new ArrayList<>() : new ArrayList<>(value); }
    public boolean isNotifyWeb() { return notifyWeb; }
    public void setNotifyWeb(boolean value) { notifyWeb = value; }
    public boolean isNotifyEmail() { return notifyEmail; }
    public void setNotifyEmail(boolean value) { notifyEmail = value; }
    public List<String> getEmails() { return emails == null ? List.of() : emails; }
    public void setEmails(List<String> value) { emails = value == null ? new ArrayList<>() : new ArrayList<>(value); }
    public int getCooldownMinutes() { return cooldownMinutes; }
    public void setCooldownMinutes(int value) { cooldownMinutes = value; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getCreatedBy() { return createdBy; }
    public void setCreatedBy(UUID value) { createdBy = value; }
}
