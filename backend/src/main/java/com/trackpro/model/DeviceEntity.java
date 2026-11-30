package com.trackpro.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UuidGenerator;

@Entity
@org.hibernate.annotations.DynamicUpdate
@jakarta.persistence.EntityListeners(com.trackpro.sms.DeviceSimChangeListener.class)
// Archived devices (V58) keep their history rows but every entity query (IMEI resolution, lists,
// repository findById) excludes them, so the IMEI can be registered again. A filter (unlike a
// class-level SQL restriction) does not apply to load-by-key or to-one associations, so historical
// telemetry, alerts, fuel and trips still resolve their archived device.
@org.hibernate.annotations.FilterDef(name = "liveDevices", autoEnabled = true, defaultCondition = "archived_at IS NULL")
@org.hibernate.annotations.Filter(name = "liveDevices")
@Table(name = "devices")
public class DeviceEntity {
    @Column(name="last_communication_at") private Instant lastCommunicationAt;
    public Instant getLastCommunicationAt(){return lastCommunicationAt;}
    public void setLastCommunicationAt(Instant value){lastCommunicationAt=value;}
    @Column(name="odometer_calibration_pending",nullable=false)
    private boolean odometerCalibrationPending;
    public boolean isOdometerCalibrationPending(){return odometerCalibrationPending;}
    public void setOdometerCalibrationPending(boolean value){odometerCalibrationPending=value;}
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name="registration_details")
    private com.trackpro.dto.device.DeviceRegistrationDetails registrationDetails;
    public com.trackpro.dto.device.DeviceRegistrationDetails getRegistrationDetails(){return registrationDetails;}
    public void setRegistrationDetails(com.trackpro.dto.device.DeviceRegistrationDetails value){registrationDetails=value;}
    @Column(name="odometer_source",length=8) private String odometerSource;
    @Column(name="gps_odometer_m") private Long gpsOdometerM;
    @Column(name="gps_odometer_lat") private Double gpsOdometerLat;
    @Column(name="gps_odometer_lon") private Double gpsOdometerLon;
    @Column(name="gps_odometer_at") private Instant gpsOdometerAt;
    public String getOdometerSource(){return odometerSource;}
    public void setOdometerSource(String value){odometerSource=value;}
    public Long getGpsOdometerM(){return gpsOdometerM;}
    public void setGpsOdometerM(Long value){gpsOdometerM=value;}
    public Double getGpsOdometerLat(){return gpsOdometerLat;}
    public Double getGpsOdometerLon(){return gpsOdometerLon;}
    public Instant getGpsOdometerAt(){return gpsOdometerAt;}
    public void setGpsOdometerAnchor(Double lat,Double lon,Instant at){gpsOdometerLat=lat;gpsOdometerLon=lon;gpsOdometerAt=at;}
    /** True when mileage comes from the tracker's own odometer rather than accumulated GPS distance. */
    public boolean hasHardwareOdometer(){return "HARDWARE".equals(odometerSource);}
    @Column(name = "protocol", length = 24)
    private String protocol;
    @Column(name = "odometer_offset_m")
    private Long odometerOffsetM;
    public String getProtocol() { return protocol; }
    public void setProtocol(String value) { protocol = value; }
    public Long getOdometerOffsetM() { return odometerOffsetM; }
    public void setOdometerOffsetM(Long value) { odometerOffsetM = value; }
    /** SIM number as last loaded or flushed; used to retire SMS correlations when the SIM changes. Not persisted. */
    @jakarta.persistence.Transient
    private String persistedSimNumber;
    @jakarta.persistence.PostLoad
    @jakarta.persistence.PostPersist
    void rememberPersistedSimNumber() { persistedSimNumber = simNumber; }
    public String getPersistedSimNumber() { return persistedSimNumber; }
    public void markSimNumberPersisted() { persistedSimNumber = simNumber; }
    @Id
    @UuidGenerator
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "owner_user_id")
    private UserEntity owner;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "device_user_assignments",
            joinColumns = @JoinColumn(name = "device_id"),
            inverseJoinColumns = @JoinColumn(name = "user_id")
    )
    private Set<UserEntity> assignedUsers = new LinkedHashSet<>();

    /** Secondary accounts that can see this device; the owning organisation keeps ownership and the licence seat. */
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "device_account_links",
            joinColumns = @JoinColumn(name = "device_id"),
            inverseJoinColumns = @JoinColumn(name = "organisation_id")
    )
    private Set<OrganisationEntity> linkedAccounts = new LinkedHashSet<>();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organisation_id")
    private OrganisationEntity organisation;

    // Unique among live devices only: PostgreSQL enforces this with V58's partial index.
    @Column(nullable = false, length = 32)
    private String imei;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 64)
    private String deviceType = "GPS Tracker";

    @Column(nullable = false, length = 32)
    private String firmware = "unknown";

    @Column(length = 64)
    private String simCard;

    @Column(length = 64)
    private String serialNo;

    @Column(length = 64)
    private String vehiclePlate;

    @Column(nullable = false, length = 32)
    private String status = "Unassigned";

    private Integer speedLimitKmh;

    @Column(columnDefinition = "TEXT")
    private String notes;

    @Column(length = 20)
    private String simNumber;

    @Column(length = 64)
    private String simApn;

    @Column(length = 64)
    private String manufacturer;

    @Column(length = 64)
    private String model;

    @Column(length = 32)
    private String simIccid;

    @Column(length = 64)
    private String mobileCarrier;

    @Column(length = 40)
    private String objectIcon = "car";

    @Column(length = 17)
    private String bleMacAddress;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "gateway_device_id")
    private DeviceEntity gatewayDevice;

    private Integer fuelMeasurementRange;
    private Double tankCapacityLiters;

    @Column(columnDefinition = "TEXT")
    private String fuelCalibrationJson;

    private Integer sensorBatteryLowMv = 3200;

    @Column(columnDefinition = "TEXT")
    private String smsCommandPasswordEncrypted;

    @Column(nullable = false, length = 30)
    private String activationStatus = "UNACTIVATED";

    @Column(nullable = false)
    private int activationAttempts = 0;

    private Instant activationAttemptedAt;

    private Instant activationConfirmedAt;

    @Column(columnDefinition = "TEXT")
    private String lastSmsReply;

    @Column(nullable = false)
    private boolean serverConfigured = false;

    @Column(nullable = false)
    private boolean apnConfigured = false;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name="data_visible_from") private Instant dataVisibleFrom;
    @Column(name="fuel_configuration_at") private Instant fuelConfigurationAt;
    public Instant getFuelConfigurationAt(){return fuelConfigurationAt;}
    public void setFuelConfigurationAt(Instant value){fuelConfigurationAt=value;}
    @Column(name="fuel_subtract_drains",nullable=false) private boolean fuelSubtractDrains=true;
    @Column(name="fuel_trusted_zones",columnDefinition="TEXT") private String fuelTrustedZones;
    public boolean isFuelSubtractDrains(){return fuelSubtractDrains;}
    public void setFuelSubtractDrains(boolean value){fuelSubtractDrains=value;}
    public String getFuelTrustedZones(){return fuelTrustedZones;}
    public void setFuelTrustedZones(String value){fuelTrustedZones=value;}
    @Column(name="archived_at") private Instant archivedAt;
    @Column(name="archived_by") private UUID archivedBy;
    public Instant getDataVisibleFrom(){return dataVisibleFrom;}public void setDataVisibleFrom(Instant value){dataVisibleFrom=value;}

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public UserEntity getOwner() { return owner; }
    public void setOwner(UserEntity owner) { this.owner = owner; }

    public Set<UserEntity> getAssignedUsers() { return assignedUsers; }
    public void setAssignedUsers(Set<UserEntity> assignedUsers) { this.assignedUsers = assignedUsers; }

    public OrganisationEntity getOrganisation() { return organisation; }
    public void setOrganisation(OrganisationEntity organisation) { this.organisation = organisation; }

    public String getImei() { return imei; }
    public void setImei(String imei) { this.imei = imei; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDeviceType() { return deviceType; }
    public void setDeviceType(String deviceType) { this.deviceType = deviceType; }

    public String getFirmware() { return firmware; }
    public void setFirmware(String firmware) { this.firmware = firmware; }

    public String getSimCard() { return simCard; }
    public void setSimCard(String simCard) { this.simCard = simCard; }

    public String getSerialNo() { return serialNo; }
    public void setSerialNo(String serialNo) { this.serialNo = serialNo; }

    public String getVehiclePlate() { return vehiclePlate; }
    public void setVehiclePlate(String vehiclePlate) { this.vehiclePlate = vehiclePlate; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Integer getSpeedLimitKmh() { return speedLimitKmh; }
    public void setSpeedLimitKmh(Integer speedLimitKmh) { this.speedLimitKmh = speedLimitKmh; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public String getSimNumber() { return simNumber; }
    public void setSimNumber(String simNumber) { this.simNumber = simNumber; }

    public String getSimApn() { return simApn; }
    public void setSimApn(String simApn) { this.simApn = simApn; }

    public String getManufacturer() { return manufacturer; }
    public void setManufacturer(String manufacturer) { this.manufacturer = manufacturer; }

    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }

    public String getSimIccid() { return simIccid; }
    public void setSimIccid(String simIccid) { this.simIccid = simIccid; }

    public String getMobileCarrier() { return mobileCarrier; }
    public void setMobileCarrier(String mobileCarrier) { this.mobileCarrier = mobileCarrier; }

    public String getObjectIcon() { return objectIcon; }
    public void setObjectIcon(String objectIcon) { this.objectIcon = objectIcon; }
    public String getBleMacAddress() { return bleMacAddress; }
    public void setBleMacAddress(String bleMacAddress) { this.bleMacAddress = bleMacAddress; }
    public DeviceEntity getGatewayDevice() { return gatewayDevice; }
    public void setGatewayDevice(DeviceEntity gatewayDevice) { this.gatewayDevice = gatewayDevice; }
    public Integer getFuelMeasurementRange() { return fuelMeasurementRange; }
    public void setFuelMeasurementRange(Integer fuelMeasurementRange) { this.fuelMeasurementRange = fuelMeasurementRange; }
    public Double getTankCapacityLiters() { return tankCapacityLiters; }
    public void setTankCapacityLiters(Double tankCapacityLiters) { this.tankCapacityLiters = tankCapacityLiters; }
    public String getFuelCalibrationJson() { return fuelCalibrationJson; }
    public void setFuelCalibrationJson(String fuelCalibrationJson) { this.fuelCalibrationJson = fuelCalibrationJson; }
    public Integer getSensorBatteryLowMv() { return sensorBatteryLowMv; }
    public void setSensorBatteryLowMv(Integer sensorBatteryLowMv) { this.sensorBatteryLowMv = sensorBatteryLowMv; }

    public String getSmsCommandPasswordEncrypted() { return smsCommandPasswordEncrypted; }
    public void setSmsCommandPasswordEncrypted(String smsCommandPasswordEncrypted) { this.smsCommandPasswordEncrypted = smsCommandPasswordEncrypted; }

    public String getActivationStatus() { return activationStatus; }
    public void setActivationStatus(String activationStatus) { this.activationStatus = activationStatus; }

    public int getActivationAttempts() { return activationAttempts; }
    public void setActivationAttempts(int activationAttempts) { this.activationAttempts = activationAttempts; }

    public Instant getActivationAttemptedAt() { return activationAttemptedAt; }
    public void setActivationAttemptedAt(Instant activationAttemptedAt) { this.activationAttemptedAt = activationAttemptedAt; }

    public Instant getActivationConfirmedAt() { return activationConfirmedAt; }
    public void setActivationConfirmedAt(Instant activationConfirmedAt) { this.activationConfirmedAt = activationConfirmedAt; }

    public String getLastSmsReply() { return lastSmsReply; }
    public void setLastSmsReply(String lastSmsReply) { this.lastSmsReply = lastSmsReply; }

    public boolean isServerConfigured() { return serverConfigured; }
    public void setServerConfigured(boolean serverConfigured) { this.serverConfigured = serverConfigured; }

    public boolean isApnConfigured() { return apnConfigured; }
    public void setApnConfigured(boolean apnConfigured) { this.apnConfigured = apnConfigured; }

    public Instant getCreatedAt() { return createdAt; }
    public Instant getArchivedAt() { return archivedAt; }
    public UUID getArchivedBy() { return archivedBy; }
    public void archive(UUID actor, Instant at) { archivedAt = at; archivedBy = actor; }
    public Set<OrganisationEntity> getLinkedAccounts() { return linkedAccounts; }
}
