package com.trackpro.model;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(
        name = "alert_notification_settings",
        uniqueConstraints = @UniqueConstraint(name = "uq_alert_notification_settings_user_key", columnNames = {"user_id", "alert_key"})
)
public class AlertNotificationSetting {
    @Id
    @UuidGenerator
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private UserEntity user;

    @Column(name = "alert_key", nullable = false, length = 80)
    private String alertKey;

    @Column(name = "alert_title", nullable = false, length = 160)
    private String alertTitle;

    @Column(name = "sub_user_name", nullable = false, length = 160)
    private String subUserName = "all";

    @Column(name = "vehicle_group_name", nullable = false, length = 160)
    private String vehicleGroupName = "all";

    @ElementCollection
    @CollectionTable(
            name = "alert_notification_setting_vehicles",
            joinColumns = @JoinColumn(name = "setting_id")
    )
    @Column(name = "device_id", nullable = false)
    private Set<UUID> vehicleIds = new LinkedHashSet<>();

    @Column(name = "web_notifications", nullable = false)
    private boolean webNotifications = true;

    @Column(name = "sound_enabled", nullable = false)
    private boolean soundEnabled = false;

    @Column(name = "mobile_app_notifications", nullable = false)
    private boolean mobileAppNotifications = true;

    @Column(name = "email_notifications", nullable = false)
    private boolean emailNotifications = false;

    @Column(name = "trips_only", nullable = false)
    private boolean tripsOnly = false;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public UserEntity getUser() { return user; }
    public void setUser(UserEntity user) { this.user = user; }

    public String getAlertKey() { return alertKey; }
    public void setAlertKey(String alertKey) { this.alertKey = alertKey; }

    public String getAlertTitle() { return alertTitle; }
    public void setAlertTitle(String alertTitle) { this.alertTitle = alertTitle; }

    public String getSubUserName() { return subUserName; }
    public void setSubUserName(String subUserName) { this.subUserName = subUserName; }

    public String getVehicleGroupName() { return vehicleGroupName; }
    public void setVehicleGroupName(String vehicleGroupName) { this.vehicleGroupName = vehicleGroupName; }

    public Set<UUID> getVehicleIds() { return vehicleIds; }
    public void setVehicleIds(Set<UUID> vehicleIds) { this.vehicleIds = vehicleIds; }

    public boolean isWebNotifications() { return webNotifications; }
    public void setWebNotifications(boolean webNotifications) { this.webNotifications = webNotifications; }

    public boolean isSoundEnabled() { return soundEnabled; }
    public void setSoundEnabled(boolean soundEnabled) { this.soundEnabled = soundEnabled; }

    public boolean isMobileAppNotifications() { return mobileAppNotifications; }
    public void setMobileAppNotifications(boolean mobileAppNotifications) { this.mobileAppNotifications = mobileAppNotifications; }

    public boolean isEmailNotifications() { return emailNotifications; }
    public void setEmailNotifications(boolean emailNotifications) { this.emailNotifications = emailNotifications; }

    public boolean isTripsOnly() { return tripsOnly; }
    public void setTripsOnly(boolean tripsOnly) { this.tripsOnly = tripsOnly; }

    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
