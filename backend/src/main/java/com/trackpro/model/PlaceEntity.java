package com.trackpro.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

@Entity @Table(name = "places", indexes = @Index(name = "idx_places_organisation", columnList = "organisation_id"))
public class PlaceEntity {
    @Id @UuidGenerator private UUID id;
    @Column(name = "organisation_id", nullable = false) private UUID organisationId;
    @Column(nullable = false, length = 200) private String name;
    @Column(length = 120) private String category;
    @Column(length = 40) private String icon;
    @Column(length = 7) private String color;
    @Column(nullable = false) private double latitude;
    @Column(nullable = false) private double longitude;
    @Column(name = "radius_m", nullable = false) private double radiusM;
    @Column(length = 5000) private String notes;
    @Column(nullable = false) private boolean active = true;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    public UUID getId() { return id; }
    public UUID getOrganisationId() { return organisationId; }
    public void setOrganisationId(UUID value) { organisationId = value; }
    public String getName() { return name; }
    public void setName(String value) { name = value; }
    public String getCategory() { return category; }
    public void setCategory(String value) { category = value; }
    public String getIcon() { return icon; }
    public void setIcon(String value) { icon = value; }
    public String getColor() { return color; }
    public void setColor(String value) { color = value; }
    public double getLatitude() { return latitude; }
    public void setLatitude(double value) { latitude = value; }
    public double getLongitude() { return longitude; }
    public void setLongitude(double value) { longitude = value; }
    public double getRadiusM() { return radiusM; }
    public void setRadiusM(double value) { radiusM = value; }
    public String getNotes() { return notes; }
    public void setNotes(String value) { notes = value; }
    public boolean isActive() { return active; }
    public void setActive(boolean value) { active = value; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
