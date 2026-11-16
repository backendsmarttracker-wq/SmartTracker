package com.trackpro.telemetry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.AlertRuleCache;
import com.trackpro.alert.service.AlertService;
import com.trackpro.alert.service.AlertRuleEvaluator;
import com.trackpro.config.TelemetryProperties;
import com.trackpro.dto.telemetry.DeviceAlertDto;
import com.trackpro.dto.telemetry.FuelReadingDto;
import com.trackpro.dto.telemetry.TelemetryEventDto;
import com.trackpro.model.DeviceAlert;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.FuelReading;
import com.trackpro.model.TelemetryEvent;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.FuelReadingRepository;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.trip.TripDetectionService;
import jakarta.transaction.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.eclipse.paho.client.mqttv3.IMqttClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

@Service
public class TelemetryService {

    private static final Logger log = LoggerFactory.getLogger(TelemetryService.class);
    private static final Pattern SMS_BATTERY_VOLTAGE = Pattern.compile("(?i)BAT\\s+VOL[:\\s]+([-+]?\\d+(?:\\.\\d+)?)");
    private static final double LOW_FUEL_THRESHOLD_PCT = 15.0;
    private static final double FUEL_DROP_THRESHOLD_PCT = 10.0;
    private static final double COLD_CHAIN_MIN_C = 2.0;
    private static final double COLD_CHAIN_MAX_C = 8.0;
    private static final Duration FUEL_DROP_WINDOW = Duration.ofMinutes(5);
    private static final Duration SENSOR_ALERT_COOLDOWN = Duration.ofMinutes(10);

    private final DeviceRepository deviceRepository;
    private final TelemetryEventRepository telemetryRepository;
    private final FuelReadingRepository fuelRepository;
    private final SimpMessagingTemplate ws;
    private final TelemetryProperties props;
    private final ObjectMapper objectMapper;
    private final Optional<DeviceStateCache> stateCache;
    private final Optional<IMqttClient> mqttClient;
    private final AlertRuleEvaluator alertRuleEvaluator;
    private final AlertService alertService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.service.OperationalAlertPolicyService alertPolicies;
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.security.DeviceQuarantine quarantine;
    private final Optional<AlertRuleCache> alertRuleCache;
    private final TripDetectionService tripDetectionService;
    private final TelemetryIngestGuard ingestGuard;
    private final ConcurrentMap<UUID, Integer> vehicleVoltageCache = new ConcurrentHashMap<>();

    @Autowired
    public TelemetryService(
            DeviceRepository deviceRepository,
            TelemetryEventRepository telemetryRepository,
            FuelReadingRepository fuelRepository,
            SimpMessagingTemplate ws,
            TelemetryProperties props,
            ObjectMapper objectMapper,
            Optional<DeviceStateCache> stateCache,
            Optional<IMqttClient> mqttClient,
            AlertRuleEvaluator alertRuleEvaluator,
            AlertService alertService,
            Optional<AlertRuleCache> alertRuleCache,
            TripDetectionService tripDetectionService,
            TelemetryIngestGuard ingestGuard
    ) {
        this.deviceRepository = deviceRepository;
        this.telemetryRepository = telemetryRepository;
        this.fuelRepository = fuelRepository;
        this.ws = ws;
        this.props = props;
        this.objectMapper = objectMapper;
        this.stateCache = stateCache;
        this.mqttClient = mqttClient;
        this.alertRuleEvaluator = alertRuleEvaluator;
        this.alertService = alertService;
        this.alertRuleCache = alertRuleCache;
        this.tripDetectionService = tripDetectionService;
        this.ingestGuard=ingestGuard;
    }

    @org.springframework.transaction.annotation.Transactional(timeout=30)
    public int ingestPacket(java.util.List<DeviceFrame> frames){
        if(frames==null||frames.isEmpty()||frames.size()>100||frames.stream().anyMatch(java.util.Objects::isNull))throw new IllegalArgumentException("A packet must contain 1–100 records");
        String imei=frames.get(0).imei();
        if(imei==null||frames.stream().anyMatch(frame->!imei.equals(frame.imei())))throw new IllegalArgumentException("A packet must belong to one tracker");
        for(var frame:frames)if(ingestTelemetry(frame)==null)throw new IllegalArgumentException("Tracker is not registered");
        return frames.size();
    }

    @Transactional
    public TelemetryEventDto ingestTelemetry(DeviceFrame frame) {
        DeviceEntity device = deviceRepository.findByImei(frame.imei()).orElse(null);
        if(device==null){quarantine.observe(frame.imei());return null;}
        String ingestKey=ingestGuard.begin(device,frame);
        if(ingestKey!=null){var duplicate=telemetryRepository.findRawIngestReceipt(device.getId(),ingestKey);if(duplicate.isPresent())return toDto(duplicate.get());}

        TelemetryEvent event = new TelemetryEvent();
        event.setDevice(device);
        event.setIngestKey(ingestKey);
        event.setEventTime((frame.eventTime() != null ? frame.eventTime() : Instant.now()).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        event.setReceivedAt(Instant.now());
        event.setLatitude(frame.latitude());
        event.setLongitude(frame.longitude());
        event.setAltitudeM(frame.altitudeM());
        event.setSpeedKph(frame.speedKph());
        event.setHeadingDeg(frame.headingDeg());
        event.setAccuracyM(frame.accuracyM());
        event.setSatellites(frame.satellites());
        event.setIgnition(frame.ignition());
        event.setVoltageMv(frame.voltageMv());
        event.setGsmSignal(frame.gsmSignal());
        event.setOdometerM(frame.odometerM());
        event.setRawPayload(frame.rawPayload());
        event.setPowerCut(frame.powerCut());event.setGpsFix(frame.gpsFix());
        event.setReportedFuelPct(frame.fuelLevelPct());event.setIngestAccountId(device.getOrganisation()==null?null:device.getOrganisation().getId());
        telemetryRepository.save(event);
        boolean historical=device.getDataVisibleFrom()!=null&&event.getEventTime().isBefore(device.getDataVisibleFrom())||telemetryRepository.existsByDeviceIdAndEventTimeAfterAndIdNot(device.getId(),event.getEventTime(),event.getId());

        if (frame.fuelLevelPct() != null) {
            persistFuelReading(device, frame.fuelLevelPct(), null, null, null, null, null, null,event.getEventTime(),!historical);
        }
        if(historical)return toDto(event);
        event.setAlertStatus("PENDING");event.setAlertNextAttempt(event.getReceivedAt());

        device.setStatus("Online");
        deviceRepository.save(device);

        TelemetryEventDto dto = toDto(event);

        com.trackpro.service.CommittedEffects.run(()->{
            if(isVehicleVoltage(frame.voltageMv())){if(vehicleVoltageCache.size()>=10000)vehicleVoltageCache.clear();vehicleVoltageCache.put(device.getId(),frame.voltageMv());}
            stateCache.ifPresent(c -> c.put(device.getId(), dto));
        });

        publishToMqtt(device.getId(), "telemetry", dto);

        com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/devices/" + device.getId() + "/telemetry", dto));
        com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/telemetry", dto));

        tripDetectionService.processTelemetry(frame, device);

        return dto;
    }

    @Transactional
    public FuelReadingDto ingestFuel(String imei, Double levelPct, Double liters, Double tempC, String tankId) {
        return ingestFuelPacket(imei, null, null, levelPct, liters, tempC, null, tankId);
    }

    @Transactional
    public FuelReadingDto ingestFuelPacket(String gatewayImei, String sensorMac, Integer rawLevel,
                                           Double levelPct, Double liters, Double tempC,
                                           Integer sensorBatteryMv, String tankId) {
        String normalisedMac = normaliseMac(sensorMac);
        DeviceEntity device = normalisedMac == null
                ? deviceRepository.findByImei(gatewayImei).orElseThrow(() -> new IllegalArgumentException("Unknown IMEI: " + gatewayImei))
                : deviceRepository.findByBleMacAddressIgnoreCase(normalisedMac)
                        .orElseThrow(() -> new IllegalArgumentException("Unknown BLE fuel sensor: " + normalisedMac));
        if (normalisedMac != null && device.getGatewayDevice() != null
                && !gatewayImei.equals(device.getGatewayDevice().getImei())) {
            throw new IllegalArgumentException("Fuel sensor " + normalisedMac + " is not assigned to gateway " + gatewayImei);
        }
        if (rawLevel != null && (levelPct == null || liters == null)) {
            double calibratedLiters = calibratedLiters(device, rawLevel);
            if (liters == null) liters = calibratedLiters;
            if (levelPct == null && device.getTankCapacityLiters() != null && device.getTankCapacityLiters() > 0) {
                levelPct = Math.max(0, Math.min(100, calibratedLiters * 100 / device.getTankCapacityLiters()));
            }
        }
        FuelReadingDto dto = persistFuelReading(device, levelPct, liters, tempC, tankId, rawLevel, sensorBatteryMv, normalisedMac);
        if (sensorBatteryMv != null && sensorBatteryMv <= Optional.ofNullable(device.getSensorBatteryLowMv()).orElse(3200)
                && canFireSensorAlert(device.getId(), AlertType.LOW_INTERNAL_BATTERY, Instant.now())) {
            fireSensorAlert(device, AlertType.LOW_INTERNAL_BATTERY, AlertSeverity.MEDIUM,
                    "Fuel sensor battery is low (" + sensorBatteryMv + " mV)", Instant.now());
        }
        return dto;
    }

    private FuelReadingDto persistFuelReading(DeviceEntity device, Double levelPct, Double liters, Double tempC,
                                               String tankId, Integer rawLevel, Integer sensorBatteryMv, String sensorMac) {
        return persistFuelReading(device,levelPct,liters,tempC,tankId,rawLevel,sensorBatteryMv,sensorMac,Instant.now(),true);
    }
    private FuelReadingDto persistFuelReading(DeviceEntity device, Double levelPct, Double liters, Double tempC,
            String tankId,Integer rawLevel,Integer sensorBatteryMv,String sensorMac,Instant sampleTime,boolean live){
        Optional<FuelReading> previousReading = fuelRepository.findTopByDeviceIdOrderByEventTimeDesc(device.getId());
        FuelReading reading = new FuelReading();
        reading.setDevice(device);
        reading.setEventTime(sampleTime);
        reading.setFuelLevelPct(levelPct);
        reading.setFuelLiters(liters);
        reading.setTemperatureC(tempC);
        reading.setTankId(tankId);
        reading.setRawLevel(rawLevel);
        reading.setSensorBatteryMv(sensorBatteryMv);
        reading.setSensorMac(sensorMac);
        fuelRepository.save(reading);
        if(live)evaluateFuelSensorAlerts(device, reading, previousReading);

        FuelReadingDto dto = new FuelReadingDto(reading.getId(), device.getId(), reading.getEventTime(),
                reading.getReceivedAt(), levelPct, liters, tempC, tankId, rawLevel, sensorBatteryMv, sensorMac);
        if(live){com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/devices/" + device.getId() + "/fuel", dto));publishToMqtt(device.getId(), "fuel", dto);}
        return dto;
    }

    private double calibratedLiters(DeviceEntity device, int rawLevel) {
        try {
            if (device.getFuelCalibrationJson() != null && !device.getFuelCalibrationJson().isBlank()) {
                JsonNode points = objectMapper.readTree(device.getFuelCalibrationJson());
                if (points.isArray() && points.size() >= 2) {
                    JsonNode lower = points.get(0);
                    JsonNode upper = points.get(points.size() - 1);
                    for (int i = 1; i < points.size(); i++) {
                        if (rawLevel <= points.get(i).path("level").asInt()) {
                            lower = points.get(i - 1);
                            upper = points.get(i);
                            break;
                        }
                    }
                    double lowLevel = lower.path("level").asDouble();
                    double highLevel = upper.path("level").asDouble();
                    double ratio = highLevel == lowLevel ? 0 : (rawLevel - lowLevel) / (highLevel - lowLevel);
                    return Math.max(0, lower.path("liters").asDouble()
                            + Math.max(0, Math.min(1, ratio)) * (upper.path("liters").asDouble() - lower.path("liters").asDouble()));
                }
            }
        } catch (Exception e) {
            log.warn("Invalid fuel calibration for device {}: {}", device.getId(), e.getMessage());
        }
        int range = Optional.ofNullable(device.getFuelMeasurementRange()).orElse(4095);
        double capacity = Optional.ofNullable(device.getTankCapacityLiters()).orElse(0.0);
        return Math.max(0, Math.min(capacity, Math.max(0, rawLevel - 1) * capacity / Math.max(1, range - 1)));
    }

    private static String normaliseMac(String value) {
        if (value == null || value.isBlank()) return null;
        String compact = value.replaceAll("[^0-9A-Fa-f]", "").toUpperCase();
        if (compact.length() != 12) throw new IllegalArgumentException("Invalid BLE MAC address");
        return compact.replaceAll("(..)(?!$)", "$1:");
    }

    private void evaluateFuelSensorAlerts(DeviceEntity device, FuelReading current, Optional<FuelReading> previousReading) {
        var defaults=new com.trackpro.service.OperationalAlertPolicyService.FuelPolicy(true,LOW_FUEL_THRESHOLD_PCT,true,FUEL_DROP_THRESHOLD_PCT,(int)FUEL_DROP_WINDOW.toMinutes());
        var policy=alertPolicies==null?defaults:alertPolicies.fuel(device,defaults);
        Instant alertTime = current.getEventTime() != null ? current.getEventTime() : Instant.now();
        Double levelPct = current.getFuelLevelPct();
        if (policy.lowEnabled() && levelPct != null && levelPct < policy.lowPercent()
                && canFireSensorAlert(device.getId(), AlertType.LOW_FUEL, alertTime)) {
            fireSensorAlert(device, AlertType.LOW_FUEL, AlertSeverity.MEDIUM,
                    "Fuel level is below " + policy.lowPercent() + "%", alertTime);
        }

        if (levelPct != null && previousReading.isPresent()) {
            FuelReading previous = previousReading.get();
            Double previousLevel = previous.getFuelLevelPct();
            Instant previousTime = previous.getEventTime();
            boolean withinWindow = previousTime != null && !previousTime.isAfter(alertTime)
                    && Duration.between(previousTime, alertTime).compareTo(Duration.ofMinutes(policy.windowMinutes())) <= 0;
            if (policy.drainEnabled() && previousLevel != null && withinWindow && previousLevel - levelPct >= policy.drainPercent()
                    && canFireSensorAlert(device.getId(), AlertType.FUEL_DRAINAGE, alertTime)) {
                fireSensorAlert(device, AlertType.FUEL_DRAINAGE, AlertSeverity.HIGH,
                        "Sudden fuel level drop; review required", alertTime);
            }
        }

        Double tempC = current.getTemperatureC();
        if (tempC != null && (tempC < COLD_CHAIN_MIN_C || tempC > COLD_CHAIN_MAX_C)
                && canFireSensorAlert(device.getId(), AlertType.TEMPERATURE_ALERT, alertTime)) {
            fireSensorAlert(device, AlertType.TEMPERATURE_ALERT, AlertSeverity.HIGH,
                    "Temperature threshold alert triggered", alertTime);
        }
    }

    private boolean canFireSensorAlert(UUID deviceId, AlertType type, Instant alertTime) {
        if (alertRuleCache.isEmpty()) return true;
        Optional<Instant> lastFired = alertRuleCache.get().getLastAlertTime(deviceId, type);
        if (lastFired.isPresent() && Duration.between(lastFired.get(), alertTime).compareTo(SENSOR_ALERT_COOLDOWN) < 0) {
            return false;
        }
        alertRuleCache.get().setLastAlertTime(deviceId, type, alertTime);
        return true;
    }

    private void fireSensorAlert(DeviceEntity device, AlertType type, AlertSeverity severity, String message, Instant alertTime) {
        alertService.fire(AlertEvent.builder()
                .deviceId(device.getId())
                .imei(device.getImei())
                .orgId(device.getOrganisation() != null ? device.getOrganisation().getId() : null)
                .alertType(type)
                .severity(severity)
                .message(message)
                .alertTime(alertTime)
                .build());
    }

    @org.springframework.beans.factory.annotation.Autowired
    private MqttOutboundPublisher outboundPublisher;

    private void publishToMqtt(UUID deviceId, String subTopic, Object payload) {
        if (props.mqtt().enabled() && mqttClient.isPresent()) outboundPublisher.publish(deviceId, subTopic, payload);
    }

    public TelemetryEventDto toDtoWithLastKnownVoltage(TelemetryEvent event) {
        TelemetryEventDto dto = toDto(event);
        if (dto.voltageMv() != null) return dto;
        Integer voltageMv = lastKnownVoltageMv(event.getDevice().getId());
        if (voltageMv == null) return dto;
        return new TelemetryEventDto(
                dto.id(), dto.deviceId(), dto.imei(), dto.eventTime(), dto.receivedAt(),
                dto.latitude(), dto.longitude(), dto.altitudeM(), dto.speedKph(), dto.headingDeg(),
                dto.accuracyM(), dto.satellites(), dto.ignition(), voltageMv,
                dto.gsmSignal(), dto.odometerM()
        );
    }

    public Integer resolveVoltageMv(UUID deviceId, Integer reportedVoltageMv) {
        Integer cached = cacheReportedVehicleVoltage(deviceId, reportedVoltageMv);
        if (cached != null && deviceRepository.findById(deviceId).map(device->device.getDataVisibleFrom()==null).orElse(false)) return cached;
        return lastKnownVoltageMv(deviceId);
    }

    public Integer lastKnownVoltageMv(UUID deviceId) {
        Integer cached = vehicleVoltageCache.get(deviceId);
        if (cached != null) return cached;
        Integer stored = telemetryRepository.findTopByDeviceIdAndVoltageMvBetweenOrderByReceivedAtDesc(deviceId, 6000, 100000)
                .map(TelemetryEvent::getVoltageMv)
                .or(() -> telemetryRepository.findTopByDeviceIdAndRawPayloadContainingIgnoreCaseOrderByReceivedAtDesc(deviceId, "BAT VOL")
                        .flatMap(event -> parseSmsBatteryVoltage(event.getRawPayload())))
                .orElse(null);
        if (stored != null) vehicleVoltageCache.put(deviceId, stored);
        return stored;
    }

    public TelemetryEventDto composeLatestTelemetry(TelemetryEvent latestReport, TelemetryEvent latestPosition) {
        if (latestReport == null && latestPosition == null) return null;
        TelemetryEvent report = latestReport != null ? latestReport : latestPosition;
        TelemetryEvent position = latestPosition != null ? latestPosition : report;
        boolean positionFresh = report.getReceivedAt() == null || position.getReceivedAt() == null
                || Math.abs(Duration.between(position.getReceivedAt(), report.getReceivedAt()).toMinutes()) < 2;
        Integer voltageMv = resolveVoltageMv(report.getDevice().getId(), report.getVoltageMv());
        return new TelemetryEventDto(
                report.getId(), report.getDevice().getId(), report.getDevice().getImei(),
                report.getEventTime(), report.getReceivedAt(),
                first(position.getLatitude(), report.getLatitude()),
                first(position.getLongitude(), report.getLongitude()),
                first(position.getAltitudeM(), report.getAltitudeM()),
                first(report.getSpeedKph(), positionFresh ? position.getSpeedKph() : 0.0),
                first(position.getHeadingDeg(), report.getHeadingDeg()),
                first(position.getAccuracyM(), report.getAccuracyM()),
                first(position.getSatellites(), report.getSatellites()),
                first(report.getIgnition(), position.getIgnition()),
                voltageMv,
                first(report.getGsmSignal(), position.getGsmSignal()),
                first(report.getOdometerM(), position.getOdometerM())
        );
    }

    private static boolean isVehicleVoltage(Integer voltageMv) {
        return voltageMv != null && voltageMv >= 6000 && voltageMv <= 100000;
    }

    private Integer cacheReportedVehicleVoltage(UUID deviceId, Integer voltageMv) {
        if (isVehicleVoltage(voltageMv)) {
            vehicleVoltageCache.put(deviceId, voltageMv);
            return voltageMv;
        }
        return vehicleVoltageCache.get(deviceId);
    }

    private static <T> T first(T preferred, T fallback) {
        return preferred != null ? preferred : fallback;
    }

    private Optional<Integer> parseSmsBatteryVoltage(String rawPayload) {
        if (rawPayload == null || rawPayload.isBlank()) return Optional.empty();
        Matcher matcher = SMS_BATTERY_VOLTAGE.matcher(rawPayload);
        if (!matcher.find()) return Optional.empty();
        try {
            double volts = Double.parseDouble(matcher.group(1));
            return Optional.of((int) Math.round(volts * 1000));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    public static TelemetryEventDto toDto(TelemetryEvent e) {
        return new TelemetryEventDto(
                e.getId(), e.getDevice().getId(), e.getDevice().getImei(),
                e.getEventTime(), e.getReceivedAt(),
                e.getLatitude(), e.getLongitude(), e.getAltitudeM(),
                e.getSpeedKph(), e.getHeadingDeg(), e.getAccuracyM(),
                e.getSatellites(), e.getIgnition(), e.getVoltageMv(),
                e.getGsmSignal(), e.getOdometerM()
        );
    }

    public static DeviceAlertDto toAlertDto(DeviceAlert a) {
        return new DeviceAlertDto(
                a.getId(), a.getDevice().getId(), a.getAlertTime(), a.getReceivedAt(),
                a.getAlertType(), a.getSeverity(), a.getMessage(),
                a.isAcknowledged(), a.getAckAt(), a.getLatitude(), a.getLongitude(),
                a.getSpeedKph(), a.getDurationSeconds(),
                a.getRelatedGeofence() != null ? a.getRelatedGeofence().getId() : null,
                a.getRelatedGeofence() != null ? a.getRelatedGeofence().getName() : null
        );
    }
}
