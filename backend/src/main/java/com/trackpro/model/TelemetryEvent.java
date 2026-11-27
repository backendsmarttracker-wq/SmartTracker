package com.trackpro.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@org.hibernate.annotations.SQLRestriction(com.trackpro.security.DeviceDataBoundary.EVENT)
@Table(name = "telemetry_events",uniqueConstraints=@jakarta.persistence.UniqueConstraint(name="uq_telemetry_device_ingest",columnNames={"device_id","ingest_key"}))
public class TelemetryEvent {

    @Id @UuidGenerator
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "device_id", nullable = false)
    private DeviceEntity device;

    @Column(nullable = false)
    private Instant eventTime;

    @Column(nullable = false)
    private Instant receivedAt = Instant.now();
    @Column(name="ingest_key",length=64) private String ingestKey;
    @Column(name="position_key",length=64) private String positionKey;
    public String getPositionKey(){return positionKey;}public void setPositionKey(String value){positionKey=value;}
    public String getIngestKey(){return ingestKey;}public void setIngestKey(String key){ingestKey=key;}
    @Column(name="power_cut") private Boolean powerCut;
    @Column(name="gps_fix") private Boolean gpsFix;
    @Column(name="alarm",length=128) private String alarm;
    @Column(name="low_internal_battery") private Boolean lowInternalBattery;
    public String getAlarm(){return alarm;}public void setAlarm(String value){alarm=value;}
    public Boolean getLowInternalBattery(){return lowInternalBattery;}public void setLowInternalBattery(Boolean value){lowInternalBattery=value;}
    @Column(name="reported_fuel_pct") private Double reportedFuelPct;
    @Column(name="ingest_account_id") private UUID ingestAccountId;
    public Double getReportedFuelPct(){return reportedFuelPct;}public void setReportedFuelPct(Double value){reportedFuelPct=value;}
    public UUID getIngestAccountId(){return ingestAccountId;}public void setIngestAccountId(UUID value){ingestAccountId=value;}
    @Column(name="alert_status",nullable=false,length=16) private String alertStatus="SKIPPED";
    @Column(name="alert_attempts",nullable=false) private int alertAttempts;
    @Column(name="alert_next_attempt") private Instant alertNextAttempt;
    @Column(name="alert_error",length=100) private String alertError;
    public Boolean getPowerCut(){return powerCut;}public void setPowerCut(Boolean value){powerCut=value;}
    public Boolean getGpsFix(){return gpsFix;}public void setGpsFix(Boolean value){gpsFix=value;}
    public String getAlertStatus(){return alertStatus;}public void setAlertStatus(String value){alertStatus=value;}
    public void setAlertNextAttempt(Instant value){alertNextAttempt=value;}

    private Double latitude;
    private Double longitude;
    @Column(name = "altitude_m")
    private Double altitudeM;
    @Column(name = "speed_kph")
    private Double speedKph;
    @Column(name = "heading_deg")
    private Double headingDeg;
    @Column(name = "accuracy_m")
    private Double accuracyM;
    private Integer satellites;
    private Boolean ignition;
    @Column(name = "voltage_mv")
    private Integer voltageMv;
    @Column(name = "gsm_signal")
    private Integer gsmSignal;
    @Column(name = "odometer_m")
    private Long odometerM;

    @Column(name = "raw_payload", columnDefinition = "TEXT")
    private String rawPayload;

    public UUID getId() { return id; }
    public DeviceEntity getDevice() { return device; }
    public void setDevice(DeviceEntity device) { this.device = device; }
    public Instant getEventTime() { return eventTime; }
    public void setEventTime(Instant eventTime) { this.eventTime = eventTime; }
    public Instant getReceivedAt() { return receivedAt; }
    public void setReceivedAt(Instant receivedAt) { this.receivedAt = receivedAt; }
    public Double getLatitude() { return latitude; }
    public void setLatitude(Double latitude) { this.latitude = latitude; }
    public Double getLongitude() { return longitude; }
    public void setLongitude(Double longitude) { this.longitude = longitude; }
    public Double getAltitudeM() { return altitudeM; }
    public void setAltitudeM(Double altitudeM) { this.altitudeM = altitudeM; }
    public Double getSpeedKph() { return speedKph; }
    public void setSpeedKph(Double speedKph) { this.speedKph = speedKph; }
    public Double getHeadingDeg() { return headingDeg; }
    public void setHeadingDeg(Double headingDeg) { this.headingDeg = headingDeg; }
    public Double getAccuracyM() { return accuracyM; }
    public void setAccuracyM(Double accuracyM) { this.accuracyM = accuracyM; }
    public Integer getSatellites() { return satellites; }
    public void setSatellites(Integer satellites) { this.satellites = satellites; }
    public Boolean getIgnition() { return ignition; }
    public void setIgnition(Boolean ignition) { this.ignition = ignition; }
    public Integer getVoltageMv() { return voltageMv; }
    public void setVoltageMv(Integer voltageMv) { this.voltageMv = voltageMv; }
    public Integer getGsmSignal() { return gsmSignal; }
    public void setGsmSignal(Integer gsmSignal) { this.gsmSignal = gsmSignal; }
    public Long getOdometerM() { return odometerM; }
    public void setOdometerM(Long odometerM) { this.odometerM = odometerM; }
    public String getRawPayload() { return rawPayload; }
    public void setRawPayload(String rawPayload) { this.rawPayload = rawPayload; }
}
