package com.trackpro.ai.insight;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "fleet_ai_insights")
public class FleetInsight {
    @Id @UuidGenerator private UUID id;
    private UUID userId;
    private UUID organisationId;
    @Column(nullable=false, length=180) private String dedupeKey;
    @Column(nullable=false, length=64) private String type;
    @Column(nullable=false, length=40) private String category;
    @Column(nullable=false, length=16) private String severity;
    @Column(nullable=false, length=200) private String title;
    @Column(nullable=false, columnDefinition="TEXT") private String summary;
    @Column(columnDefinition="TEXT") private String reason;
    private String entityType;
    private UUID entityId;
    private String entityName;
    @Column(columnDefinition="TEXT") private String metricJson;
    @Column(columnDefinition="TEXT") private String recommendedAction;
    @Column(columnDefinition="TEXT") private String metadataJson;
    @Column(nullable=false, length=24) private String status = "ACTIVE";
    @Column(nullable=false) private Instant firstObservedAt;
    @Column(nullable=false) private Instant lastObservedAt;
    private Instant expiresAt;
    private Instant acknowledgedAt;
    private UUID acknowledgedBy;
    private Instant resolvedAt;
    @Column(nullable=false) private Instant createdAt = Instant.now();
    @Column(nullable=false) private Instant updatedAt = Instant.now();

    public UUID getId(){return id;} public UUID getUserId(){return userId;} public void setUserId(UUID v){userId=v;}
    public UUID getOrganisationId(){return organisationId;} public void setOrganisationId(UUID v){organisationId=v;}
    public String getDedupeKey(){return dedupeKey;} public void setDedupeKey(String v){dedupeKey=v;}
    public String getType(){return type;} public void setType(String v){type=v;} public String getCategory(){return category;} public void setCategory(String v){category=v;}
    public String getSeverity(){return severity;} public void setSeverity(String v){severity=v;} public String getTitle(){return title;} public void setTitle(String v){title=v;}
    public String getSummary(){return summary;} public void setSummary(String v){summary=v;} public String getReason(){return reason;} public void setReason(String v){reason=v;}
    public String getEntityType(){return entityType;} public void setEntityType(String v){entityType=v;} public UUID getEntityId(){return entityId;} public void setEntityId(UUID v){entityId=v;}
    public String getEntityName(){return entityName;} public void setEntityName(String v){entityName=v;} public String getMetricJson(){return metricJson;} public void setMetricJson(String v){metricJson=v;}
    public String getRecommendedAction(){return recommendedAction;} public void setRecommendedAction(String v){recommendedAction=v;} public String getMetadataJson(){return metadataJson;} public void setMetadataJson(String v){metadataJson=v;}
    public String getStatus(){return status;} public void setStatus(String v){status=v;} public Instant getFirstObservedAt(){return firstObservedAt;} public void setFirstObservedAt(Instant v){firstObservedAt=v;}
    public Instant getLastObservedAt(){return lastObservedAt;} public void setLastObservedAt(Instant v){lastObservedAt=v;} public Instant getExpiresAt(){return expiresAt;} public void setExpiresAt(Instant v){expiresAt=v;}
    public Instant getAcknowledgedAt(){return acknowledgedAt;} public void setAcknowledgedAt(Instant v){acknowledgedAt=v;} public UUID getAcknowledgedBy(){return acknowledgedBy;} public void setAcknowledgedBy(UUID v){acknowledgedBy=v;}
    public Instant getResolvedAt(){return resolvedAt;} public void setResolvedAt(Instant v){resolvedAt=v;} public Instant getCreatedAt(){return createdAt;} public Instant getUpdatedAt(){return updatedAt;} public void setUpdatedAt(Instant v){updatedAt=v;}
}
