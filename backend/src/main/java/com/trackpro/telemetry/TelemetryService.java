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
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.trackpro.service.DeviceAccountLinks accountLinks;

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
    /**
     * Newest known value of each status field a tracker does not repeat in every report. Keyed by device and its
     * data-visibility boundary: an ownership transfer changes the boundary and invalidates the entry.
     */
    private record LastKnown(Instant boundary, Integer voltageMv, Integer gsmSignal, Boolean ignition, Boolean powerCut,
                             Boolean lowInternalBattery, Instant expiresAt) {
        boolean sameOwner(DeviceEntity device) { return java.util.Objects.equals(boundary, device.getDataVisibleFrom()); }
        /** Values of {@code older} fill only the fields this entry does not know. */
        LastKnown orElse(LastKnown older) {
            return new LastKnown(boundary, first(voltageMv, older.voltageMv), first(gsmSignal, older.gsmSignal), first(ignition, older.ignition),
                    first(powerCut, older.powerCut), first(lowInternalBattery, older.lowInternalBattery), expiresAt);
        }
    }
    private static final int LAST_KNOWN_CACHE_LIMIT = 10000;
    private static final Duration LAST_KNOWN_CACHE_TTL = Duration.ofMinutes(5);
    /** Reports read to find a status field. Never search the whole history: many trackers never send some fields. */
    static final int LAST_KNOWN_REPORTS = 500;
    private static final Pattern HEX_ONLY = Pattern.compile("[0-9A-Fa-f]*");
    private final ConcurrentMap<UUID, LastKnown> lastKnownCache = new ConcurrentHashMap<>();
    @Autowired private org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired(required = false) private TelemetryRejectionLog rejectionLog;
    /** Newest report per device for fleet-wide reads; maintained under the ingestion lock in this transaction. */
    @Autowired(required = false) private DeviceLatestStateStore latestState;
    @Autowired private com.trackpro.repository.TelemetryAlertJobRepository alertJobs;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate gatewayJdbc;
    @org.springframework.beans.factory.annotation.Value("${trackpro.gateway.enabled:false}") private boolean gatewayEnabled;
    @Autowired private com.trackpro.service.FuelDetectionService fuelDetections;
    @Autowired private GpsQualityPolicy gpsQuality;
    @Autowired private com.trackpro.service.FuelHistoryReconciliation fuelHistory;
    @Autowired(required=false) private com.trackpro.trip.TripGapReconciliation tripGaps;
    @Autowired private com.trackpro.service.EffectiveFuelPolicy effectiveFuelPolicy;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entities;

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

    /**
     * Stores each record of one tracker packet in its own transaction. Records that can never be stored are
     * quarantined (counted per tracker and reason) instead of blocking the tracker's buffer. Returns the number
     * of records durably handled (committed, duplicate or quarantined) only after every one of them has committed;
     * an unregistered tracker or any storage failure throws, so the caller sends no acknowledgement and the
     * tracker retransmits. Retransmitted timestamped records are idempotent through the ingest key.
     */
    public int ingestPacket(java.util.List<DeviceFrame> frames){
        if(frames==null||frames.isEmpty()||frames.size()>100||frames.stream().anyMatch(java.util.Objects::isNull))throw new IllegalArgumentException("A packet must contain 1–100 records");
        String imei=frames.get(0).imei();
        if(imei==null||frames.stream().anyMatch(frame->!imei.equals(frame.imei())))throw new IllegalArgumentException("A packet must belong to one tracker");
        DeviceEntity tracker=deviceRepository.findByImei(imei).orElse(null);
        if(tracker==null){if(quarantine!=null)quarantine.observe(imei);throw new IllegalArgumentException("Tracker is not registered");}
        var perRecord=new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        perRecord.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);perRecord.setTimeout(30);
        int handled=0;
        for(var frame:frames){
            try{
                if(perRecord.execute(status->ingestTelemetry(frame))==null)throw new IllegalStateException("Tracker registration changed during ingestion");
            }catch(IllegalArgumentException invalid){
                if(rejectionLog==null)throw invalid;
                String reason=invalid instanceof TelemetryRejectedException rejected?rejected.reason():TelemetryRejectionLog.INVALID_RECORD;
                rejectionLog.record(tracker.getId(),reason,frame.eventTime());
                log.warn("Quarantined telemetry record from device {} ({})",tracker.getId(),reason);
            }
            handled++;
        }
        return handled;
    }

    @Transactional
    public TelemetryEventDto ingestTelemetry(DeviceFrame frame) {
        return storeTelemetry(frame,false,null);
    }

    @Transactional
    public TelemetryEventDto ingestGatewayTelemetry(DeviceFrame frame,Instant physicalReceipt) {
        return storeTelemetry(frame,true,physicalReceipt);
    }
    @Transactional
    public TelemetryEventDto ingestGatewayTelemetry(DeviceFrame frame,Instant physicalReceipt,boolean shadow) {
        return storeTelemetry(frame,true,physicalReceipt,shadow);
    }

    private TelemetryEventDto storeTelemetry(DeviceFrame input,boolean fromGateway,Instant physicalReceipt) {
        return storeTelemetry(input,fromGateway,physicalReceipt,false);
    }
    private TelemetryEventDto storeTelemetry(DeviceFrame input,boolean fromGateway,Instant physicalReceipt,boolean shadow) {
        DeviceEntity device = deviceRepository.findByImei(input.imei()).orElse(null);
        if(device==null){quarantine.observe(input.imei());return null;}
        String ingestKey=ingestGuard.begin(device,input);
        DeviceFrame frame=gpsQuality.filter(device,input);
        if(gatewayEnabled){
            var links=gatewayJdbc.queryForList("SELECT enabled,activated_at,pending_native FROM tracking_gateway_devices WHERE device_id=? FOR UPDATE",device.getId());
            var link=links.isEmpty()?null:links.get(0);
            if(fromGateway){
                if(link==null||!Boolean.TRUE.equals(link.get("enabled"))&&!Boolean.TRUE.equals(link.get("pending_native")))throw new IllegalArgumentException("Tracker gateway has not been provisioned");
                shadow=shadow||link.get("activated_at")==null;
            }else if(link!=null&&link.get("activated_at")!=null){
                boolean verified=frame.latitude()!=null&&frame.longitude()!=null&&!Boolean.FALSE.equals(frame.gpsFix());
                if(Boolean.TRUE.equals(link.get("pending_native"))&&verified)gatewayJdbc.update("UPDATE tracking_gateway_devices SET enabled=false,activated_at=NULL,pending_native=false,updated_at=CURRENT_TIMESTAMP WHERE device_id=?",device.getId());
                else shadow=true;
            }
        }else if(fromGateway)throw new IllegalStateException("Gateway ingestion is disabled");
        Instant communication=physicalReceipt==null?Instant.now():physicalReceipt;
        if(device.getLastCommunicationAt()==null||communication.isAfter(device.getLastCommunicationAt())){
            device.setLastCommunicationAt(communication);
            if(communication.isAfter(Instant.now().minusSeconds(900)))device.setStatus("Online");
            deviceRepository.save(device);
            alertRuleCache.ifPresent(cache->com.trackpro.service.CommittedEffects.run(()->cache.setLastSeen(device.getId(),communication)));
        }
        if(ingestKey!=null){var duplicate=telemetryRepository.findRawIngestReceipt(device.getId(),ingestKey);if(duplicate.isPresent())return toDto(duplicate.get());}
        if(shadow){
            // Non-authoritative intake is diagnostic evidence, never canonical geometry, fuel or report input.
            gatewayJdbc.update("""
                INSERT INTO tracking_intake_diagnostics(device_id,source,captured_at,received_at,raw_payload) VALUES(?,?,?,?,?)
                ON CONFLICT(device_id,source) DO UPDATE SET captured_at=EXCLUDED.captured_at,received_at=EXCLUDED.received_at,
                    raw_payload=EXCLUDED.raw_payload,observations=tracking_intake_diagnostics.observations+1
                """,device.getId(),fromGateway?"GATEWAY":"NATIVE",frame.eventTime()==null?null:java.sql.Timestamp.from(frame.eventTime()),java.sql.Timestamp.from(communication),frame.rawPayload());
            return telemetryRepository.findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(device.getId()).map(TelemetryService::toDto).orElse(null);
        }
        String positionKey=PositionIdentity.key(frame);
        if(positionKey!=null){var duplicate=telemetryRepository.findFirstByDeviceIdAndPositionKey(device.getId(),positionKey);if(duplicate.isPresent())return toDto(duplicate.get());}

        TelemetryEvent event = new TelemetryEvent();
        event.setDevice(device);
        event.setIngestKey(ingestKey);
        event.setPositionKey(positionKey);
        event.setEventTime((frame.eventTime() != null ? frame.eventTime() : Instant.now()).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        event.setReceivedAt(physicalReceipt==null?Instant.now():physicalReceipt);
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
        if(!shadow&&frame.odometerM()!=null&&!device.hasHardwareOdometer()){
            // The tracker started reporting its own odometer: keep a GPS-based calibration continuous.
            if(!device.isOdometerCalibrationPending()&&device.getOdometerOffsetM()!=null&&device.getGpsOdometerM()!=null)
                device.setOdometerOffsetM(device.getGpsOdometerM()+device.getOdometerOffsetM()-frame.odometerM());
            device.setOdometerSource("HARDWARE");
        }
        if(!shadow&&device.isOdometerCalibrationPending()&&frame.odometerM()!=null){device.setOdometerOffsetM(device.getOdometerOffsetM()-frame.odometerM());device.setOdometerCalibrationPending(false);}
        if(!shadow&&frame.odometerM()==null&&!device.hasHardwareOdometer())advanceGpsOdometer(device,frame.latitude(),frame.longitude(),frame.speedKph(),frame.gpsFix(),event.getEventTime());
        event.setRawPayload(frame.rawPayload());
        event.setPowerCut(frame.powerCut());event.setGpsFix(frame.gpsFix());
        event.setAlarm(frame.alarm());event.setLowInternalBattery(frame.lowInternalBattery());
        event.setReportedFuelPct(frame.fuelLevelPct());event.setIngestAccountId(device.getOrganisation()==null?null:device.getOrganisation().getId());
        telemetryRepository.save(event);
        if(latestState!=null&&!shadow)latestState.record(event);
        // Only newer valid positions make a record historical: heartbeats and other position-less frames stamped
        // with server time must not demote the next real fix whose device time is slightly older.
        boolean archivedArrival=physicalReceipt!=null&&physicalReceipt.isBefore(Instant.now().minusSeconds(300));
        boolean archivedCapture=event.getEventTime().isBefore(Instant.now().minusSeconds(300));
        boolean historical=shadow||archivedArrival||archivedCapture||device.getDataVisibleFrom()!=null&&event.getEventTime().isBefore(device.getDataVisibleFrom())||telemetryRepository.existsNewerValidPosition(device.getId(),event.getEventTime(),event.getId());

        if (frame.fuelLevelPct() != null) {
            Double pct=frame.fuelLevelPct()>=0&&frame.fuelLevelPct()<=100?frame.fuelLevelPct():null;
            Double capacity=device.getTankCapacityLiters();
            Double liters=pct!=null&&capacity!=null&&Double.isFinite(capacity)&&capacity>0&&!event.getEventTime().isBefore(com.trackpro.service.FuelMeasurementBoundary.start(device))?pct*capacity/100:null;
            persistFuelReading(device, pct, liters, null, null, null, null, null,event.getEventTime(),!historical,null,physicalReceipt);
        }
        if(historical){
            // A late alarm record (a newer position already exists) still raises its alarm once; position-derived
            // rules are skipped for it. Records from before an ownership transfer never alert.
            boolean visible=device.getDataVisibleFrom()==null||!event.getEventTime().isBefore(device.getDataVisibleFrom());
            // Safety alarms (SOS, power cut, tamper) delayed by poor coverage still alert within an hour of capture.
            boolean recentAlarm=!event.getEventTime().isBefore(Instant.now().minusSeconds(3600));
            if(visible&&!shadow&&!archivedArrival&&recentAlarm&&DeviceAlarm.hasIncident(frame.alarm()))alertJobs.save(new com.trackpro.model.TelemetryAlertJob(event,true));
            // Buffered positions never reach live trip detection; the gap replay recovers the journeys they describe.
            if(visible&&!shadow&&tripGaps!=null&&frame.latitude()!=null&&frame.longitude()!=null&&!Boolean.FALSE.equals(frame.gpsFix()))tripGaps.enqueue(device.getId(),event.getEventTime());
            return toDto(event);
        }
        if(canTriggerAlertRules(frame,()->previousIgnition(device.getId(),event),()->previousFlag(telemetryRepository.findPreviousPowerCut(device.getId(),event.getEventTime(),event.getId(),org.springframework.data.domain.PageRequest.of(0,1))),
                ()->previousFlag(telemetryRepository.findPreviousLowInternalBattery(device.getId(),event.getEventTime(),event.getId(),org.springframework.data.domain.PageRequest.of(0,1)))))alertJobs.save(new com.trackpro.model.TelemetryAlertJob(event));
        else{Instant seen=communication;alertRuleCache.ifPresent(cache->com.trackpro.service.CommittedEffects.run(()->cache.setLastSeen(device.getId(),seen)));}

        device.setStatus("Online");
        deviceRepository.save(device);

        TelemetryEventDto dto = toLiveDto(event);

        com.trackpro.service.CommittedEffects.run(()->{
            rememberReported(device,frame);
            stateCache.ifPresent(c -> c.put(device.getId(), dto));
        });

        publishToMqtt(device.getId(), "telemetry", dto);

        com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/devices/" + device.getId() + "/telemetry", dto));
        com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/telemetry", dto));
        java.util.UUID account=device.getOrganisation()==null?null:device.getOrganisation().getId();
        if(account!=null)com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/accounts/" + account + "/telemetry", dto));
        if(accountLinks!=null)for(java.util.UUID linked:accountLinks.accounts(device.getId()))if(!linked.equals(account))com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/accounts/" + linked + "/telemetry", dto));

        if(frame.latitude()!=null&&frame.longitude()!=null&&!Boolean.FALSE.equals(frame.gpsFix()))tripDetectionService.processTelemetry(frame, device);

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
        return ingestFuelPacket(gatewayImei, sensorMac, rawLevel, levelPct, liters, tempC, sensorBatteryMv, tankId, null);
    }

    /**
     * Stores a fuel sample. When {@code sampleTime} (device capture time) is supplied the sample receives an
     * idempotency fingerprint, so a redelivered message returns the stored reading without a second row or alert.
     * Without it the sample is stamped with server time and has no identity (legacy HTTP/manual callers).
     */
    @Transactional
    public FuelReadingDto ingestFuelPacket(String gatewayImei, String sensorMac, Integer rawLevel,
                                           Double levelPct, Double liters, Double tempC,
                                           Integer sensorBatteryMv, String tankId, Instant sampleTime) {
        String normalisedMac = normaliseMac(sensorMac);
        DeviceEntity device = normalisedMac == null
                ? deviceRepository.findByImei(gatewayImei).orElseThrow(() -> new IllegalArgumentException("Unknown IMEI: " + gatewayImei))
                : deviceRepository.findByBleMacAddressIgnoreCase(normalisedMac)
                        .orElseThrow(() -> new IllegalArgumentException("Unknown BLE fuel sensor: " + normalisedMac));
        entities.refresh(device,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        for(Double value:new Double[]{levelPct,liters,tempC})if(value!=null&&!Double.isFinite(value))throw new IllegalArgumentException("Fuel measurements must be finite");
        if(levelPct!=null&&(levelPct<0||levelPct>100)||liters!=null&&(liters<0||device.getTankCapacityLiters()!=null&&liters>device.getTankCapacityLiters())||rawLevel!=null&&rawLevel<0)throw new IllegalArgumentException("Fuel measurement is outside its physical range");
        if(levelPct!=null&&liters!=null&&device.getTankCapacityLiters()!=null&&Math.abs(liters-levelPct*device.getTankCapacityLiters()/100)>Math.max(1,device.getTankCapacityLiters()*.01))throw new IllegalArgumentException("Fuel percentage and litre values disagree");
        if (normalisedMac != null && device.getGatewayDevice() != null
                && !gatewayImei.equals(device.getGatewayDevice().getImei())) {
            throw new IllegalArgumentException("Fuel sensor " + normalisedMac + " is not assigned to gateway " + gatewayImei);
        }
        if (rawLevel != null && (levelPct == null || liters == null)) {
            Double calibratedLiters = calibratedLiters(device, rawLevel);
            if (liters == null) liters = calibratedLiters;
            if (levelPct == null && calibratedLiters != null && device.getTankCapacityLiters() != null && device.getTankCapacityLiters() > 0) {
                levelPct = Math.max(0, Math.min(100, calibratedLiters * 100 / device.getTankCapacityLiters()));
            }
        }
        String ingestKey = null;
        boolean live = true;
        Instant capturedAt = Instant.now();
        if (sampleTime != null) {
            if (sampleTime.isAfter(capturedAt.plusSeconds(300))) throw new TelemetryRejectedException("CLOCK_AHEAD", "Fuel sensor clock is too far ahead");
            capturedAt = sampleTime.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            ingestKey = com.trackpro.security.TokenHasher.sha256Hex(String.join("|", "fuel", String.valueOf(gatewayImei), String.valueOf(normalisedMac),
                    String.valueOf(tankId), capturedAt.toString(), String.valueOf(rawLevel), String.valueOf(levelPct), String.valueOf(liters),
                    String.valueOf(tempC), String.valueOf(sensorBatteryMv)));
            var duplicate = fuelRepository.findRawIngestReceipt(device.getId(), ingestKey);
            if (duplicate.isPresent()) return toFuelDto(duplicate.get(), device);
            Instant at = capturedAt;
            live = (device.getDataVisibleFrom() == null || !at.isBefore(device.getDataVisibleFrom()))
                    && fuelRepository.findTopByDeviceIdOrderByEventTimeDesc(device.getId()).map(latest -> !at.isBefore(latest.getEventTime())).orElse(true);
        }
        FuelReadingDto dto = persistFuelReading(device, levelPct, liters, tempC, tankId, rawLevel, sensorBatteryMv, normalisedMac, capturedAt, live, ingestKey);
        if (live && sensorBatteryMv != null && sensorBatteryMv <= Optional.ofNullable(device.getSensorBatteryLowMv()).orElse(3200)
                && canFireSensorAlert(device.getId(), AlertType.LOW_INTERNAL_BATTERY, capturedAt)) {
            fireSensorAlert(device, AlertType.LOW_INTERNAL_BATTERY, AlertSeverity.MEDIUM,
                    "Fuel sensor battery is low (" + sensorBatteryMv + " mV)", capturedAt);
        }
        return dto;
    }

    private FuelReadingDto persistFuelReading(DeviceEntity device, Double levelPct, Double liters, Double tempC,
            String tankId,Integer rawLevel,Integer sensorBatteryMv,String sensorMac,Instant sampleTime,boolean live){
        return persistFuelReading(device,levelPct,liters,tempC,tankId,rawLevel,sensorBatteryMv,sensorMac,sampleTime,live,null);
    }
    private static FuelReadingDto toFuelDto(FuelReading reading, DeviceEntity device) {
        return new FuelReadingDto(reading.getId(), device.getId(), reading.getEventTime(), reading.getReceivedAt(), reading.getFuelLevelPct(),
                reading.getFuelLiters(), reading.getTemperatureC(), reading.getTankId(), reading.getRawLevel(), reading.getSensorBatteryMv(), reading.getSensorMac());
    }
    private FuelReadingDto persistFuelReading(DeviceEntity device, Double levelPct, Double liters, Double tempC,
            String tankId,Integer rawLevel,Integer sensorBatteryMv,String sensorMac,Instant sampleTime,boolean live,String ingestKey){
        return persistFuelReading(device,levelPct,liters,tempC,tankId,rawLevel,sensorBatteryMv,sensorMac,sampleTime,live,ingestKey,null);
    }
    private FuelReadingDto persistFuelReading(DeviceEntity device, Double levelPct, Double liters, Double tempC,
            String tankId,Integer rawLevel,Integer sensorBatteryMv,String sensorMac,Instant sampleTime,boolean live,String ingestKey,Instant physicalReceipt){
        Optional<FuelReading> previousReading = fuelRepository.findTopByDeviceIdOrderByEventTimeDesc(device.getId());
        FuelReading reading = new FuelReading();
        reading.setDevice(device);
        reading.setEventTime(sampleTime);
        if(physicalReceipt!=null)reading.setReceivedAt(physicalReceipt);
        reading.setFuelLevelPct(levelPct);
        reading.setFuelLiters(liters);
        reading.setTemperatureC(tempC);
        reading.setTankId(tankId);
        reading.setRawLevel(rawLevel);
        reading.setSensorBatteryMv(sensorBatteryMv);
        reading.setSensorMac(sensorMac);
        reading.setIngestKey(ingestKey);
        fuelRepository.save(reading);
        fuelHistory.enqueue(reading);
        if(live)fuelDetections.observe(reading);
        if(live)evaluateFuelSensorAlerts(device, reading, previousReading);

        FuelReadingDto dto = new FuelReadingDto(reading.getId(), device.getId(), reading.getEventTime(),
                reading.getReceivedAt(), levelPct, liters, tempC, tankId, rawLevel, sensorBatteryMv, sensorMac);
        if(live){com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/devices/" + device.getId() + "/fuel", dto));publishToMqtt(device.getId(), "fuel", dto);}
        return dto;
    }

    private Double calibratedLiters(DeviceEntity device, int rawLevel) {
        try {
            if (device.getFuelCalibrationJson() != null && !device.getFuelCalibrationJson().isBlank()) {
                JsonNode points = objectMapper.readTree(device.getFuelCalibrationJson());
                if (points.isArray() && points.size() >= 2) {
                    if(rawLevel<points.get(0).path("level").asDouble()||rawLevel>points.get(points.size()-1).path("level").asDouble())return null;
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
        return null;
    }

    /** Called inside the gateway receipt transaction; source identity survives replay and restart. */
    @Transactional
    public FuelReadingDto ingestMappedFuel(DeviceEntity sensor,String gatewayImei,Double pct,Double liters,Instant at,String source,Instant physicalReceipt){
        if(sensor.getGatewayDevice()==null||!gatewayImei.equals(sensor.getGatewayDevice().getImei()))throw new IllegalArgumentException("Fuel gateway mismatch");
        gatewayJdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",sensor.getId());
        String key=com.trackpro.security.TokenHasher.sha256Hex("mapped|"+sensor.getId()+"|"+source);
        var duplicate=fuelRepository.findRawIngestReceipt(sensor.getId(),key);
        if(duplicate.isPresent())return toFuelDto(duplicate.get(),sensor);
        boolean live=fuelRepository.findTopByDeviceIdOrderByEventTimeDesc(sensor.getId()).map(previous->!at.isBefore(previous.getEventTime())).orElse(true);
        live=live&&physicalReceipt!=null&&!physicalReceipt.isBefore(Instant.now().minusSeconds(300))&&!at.isBefore(Instant.now().minusSeconds(300));
        return persistFuelReading(sensor,pct,liters,null,sensor.getId().toString().replace("-",""),null,null,sensor.getBleMacAddress(),at,live,key,physicalReceipt);
    }

    private static String normaliseMac(String value) {
        if (value == null || value.isBlank()) return null;
        String compact = value.replaceAll("[^0-9A-Fa-f]", "").toUpperCase();
        if (compact.length() != 12) throw new IllegalArgumentException("Invalid BLE MAC address");
        return compact.replaceAll("(..)(?!$)", "$1:");
    }

    private void evaluateFuelSensorAlerts(DeviceEntity device, FuelReading current, Optional<FuelReading> previousReading) {
        var defaults=new com.trackpro.service.OperationalAlertPolicyService.FuelPolicy(true,LOW_FUEL_THRESHOLD_PCT,true,FUEL_DROP_THRESHOLD_PCT,(int)FUEL_DROP_WINDOW.toMinutes());
        var policy=effectiveFuelPolicy==null?(alertPolicies==null?defaults:alertPolicies.fuel(device,defaults)):effectiveFuelPolicy.forSensor(device);
        Instant alertTime = current.getEventTime() != null ? current.getEventTime() : Instant.now();
        Double levelPct = current.getFuelLevelPct();
        if (policy.lowEnabled() && levelPct != null && levelPct < policy.lowPercent()
                && canFireSensorAlert(device.getId(), AlertType.LOW_FUEL, alertTime)) {
            fireSensorAlert(device, AlertType.LOW_FUEL, AlertSeverity.MEDIUM,
                    "Fuel level is below " + policy.lowPercent() + "%", alertTime,levelPct);
        }

        // Fuel-loss notifications are emitted only by the confirmed event ledger.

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
        fireSensorAlert(device,type,severity,message,alertTime,null);
    }
    private void fireSensorAlert(DeviceEntity device, AlertType type, AlertSeverity severity, String message, Instant alertTime,Double fuelPercent) {
        alertService.fire(AlertEvent.builder()
                .deviceId(device.getId())
                .imei(device.getImei())
                .orgId(device.getOrganisation() != null ? device.getOrganisation().getId() : null)
                .alertType(type)
                .severity(severity)
                .message(message)
                .alertTime(alertTime)
                .fuelPercent(fuelPercent)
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
        Integer voltageMv = lastKnownVoltageMv(event.getDevice());
        if (voltageMv == null) return dto;
        return new TelemetryEventDto(
                dto.id(), dto.deviceId(), dto.imei(), dto.eventTime(), dto.receivedAt(),
                dto.latitude(), dto.longitude(), dto.altitudeM(), dto.speedKph(), dto.headingDeg(),
                dto.accuracyM(), dto.satellites(), dto.ignition(), voltageMv,
                dto.gsmSignal(), dto.odometerM(), dto.positionTime(), dto.lastCommunicationAt(), dto.powerCut(), dto.lowInternalBattery()
        );
    }

    /** Last vehicle voltage visible to the device's current account, or null when recent reports carry none. */
    public Integer lastKnownVoltageMv(DeviceEntity device) {
        return lastKnown(device).voltageMv();
    }

    private LastKnown lastKnown(DeviceEntity device) {
        LastKnown cached = lastKnownCache.get(device.getId());
        if (cached != null && !cached.sameOwner(device)) cached = null;
        if (cached != null && Instant.now().isBefore(cached.expiresAt())) return cached;
        Integer voltageMv = null, gsmSignal = null;
        Boolean ignition = null, powerCut = null, lowInternalBattery = null;
        for (var report : telemetryRepository.findRecentStatus(device.getId(), org.springframework.data.domain.PageRequest.of(0, LAST_KNOWN_REPORTS))) {
            // Newest first: everything from here on was reported under the previous account.
            if (device.getDataVisibleFrom() != null && report.getEventTime() != null && report.getEventTime().isBefore(device.getDataVisibleFrom())) break;
            if (voltageMv == null) voltageMv = isVehicleVoltage(report.getVoltageMv()) ? report.getVoltageMv()
                    : parseSmsBatteryVoltage(report.getVoltageText()).orElse(null);
            gsmSignal = first(gsmSignal, report.getGsmSignal());
            ignition = first(ignition, report.getIgnition());
            powerCut = first(powerCut, report.getPowerCut());
            lowInternalBattery = first(lowInternalBattery, report.getLowInternalBattery());
        }
        LastKnown loaded = new LastKnown(device.getDataVisibleFrom(), voltageMv, gsmSignal, ignition, powerCut, lowInternalBattery,
                Instant.now().plus(LAST_KNOWN_CACHE_TTL));
        if (cached != null) loaded = loaded.orElse(cached);
        if (lastKnownCache.size() >= LAST_KNOWN_CACHE_LIMIT) lastKnownCache.clear();
        lastKnownCache.put(device.getId(), loaded);
        return loaded;
    }

    /** Keeps an already loaded entry current; a device nobody has looked at is loaded on first read. */
    private void rememberReported(DeviceEntity device, DeviceFrame frame) {
        lastKnownCache.computeIfPresent(device.getId(), (id, known) -> {
            if (!known.sameOwner(device)) return null;
            Integer voltageMv = isVehicleVoltage(frame.voltageMv()) ? frame.voltageMv() : parseSmsBatteryVoltage(frame.rawPayload()).orElse(null);
            return new LastKnown(known.boundary(), voltageMv, frame.gsmSignal(), frame.ignition(), frame.powerCut(),
                    frame.lowInternalBattery(), known.expiresAt()).orElse(known);
        });
    }

    public TelemetryEventDto composeLatestTelemetry(TelemetryEvent latestReport, TelemetryEvent latestPosition) {
        if (latestReport == null && latestPosition == null) return null;
        TelemetryEvent report = latestReport != null ? latestReport : latestPosition;
        TelemetryEvent position = latestPosition != null ? latestPosition : report;
        boolean positionFresh = report.getEventTime() == null || position.getEventTime() == null
                || Math.abs(Duration.between(position.getEventTime(), report.getEventTime()).toMinutes()) < 2;
        LastKnown known = lastKnown(report.getDevice());
        Boolean ignition = first(first(report.getIgnition(), known.ignition()), position.getIgnition());
        // Without a recent fix a parked vehicle stands still; for a running one the speed is simply not known.
        Double speedWithoutFix = Boolean.FALSE.equals(ignition) ? Double.valueOf(0.0) : null;
        // A report flagged as an invalid fix never supplies coordinates on its own.
        boolean invalidOnly = latestPosition == null && Boolean.FALSE.equals(report.getGpsFix());
        return new TelemetryEventDto(
                report.getId(), report.getDevice().getId(), report.getDevice().getImei(),
                report.getEventTime(), report.getReceivedAt(),
                invalidOnly ? null : first(position.getLatitude(), report.getLatitude()),
                invalidOnly ? null : first(position.getLongitude(), report.getLongitude()),
                first(position.getAltitudeM(), report.getAltitudeM()),
                first(report.getSpeedKph(), positionFresh ? position.getSpeedKph() : speedWithoutFix),
                first(position.getHeadingDeg(), report.getHeadingDeg()),
                first(position.getAccuracyM(), report.getAccuracyM()),
                first(position.getSatellites(), report.getSatellites()),
                ignition,
                isVehicleVoltage(report.getVoltageMv()) ? report.getVoltageMv() : known.voltageMv(),
                first(first(report.getGsmSignal(), known.gsmSignal()), position.getGsmSignal()),
                calibratedOdometer(report.getDevice(), first(report.getOdometerM(), position.getOdometerM())),
                invalidOnly?null:position.getEventTime(),report.getDevice().getLastCommunicationAt()==null?report.getReceivedAt():report.getDevice().getLastCommunicationAt(),
                first(report.getPowerCut(), known.powerCut()), first(report.getLowInternalBattery(), known.lowInternalBattery())
        );
    }

    private static boolean isVehicleVoltage(Integer voltageMv) {
        return voltageMv != null && voltageMv >= 6000 && voltageMv <= 100000;
    }

    /**
     * Whether a live frame can make any alert rule fire. A frame enqueues no alert job only when ALL hold:
     * no position, speed, heading, odometer, fuel, voltage or satellite field; power cut not reported; GPS fix not
     * reported lost; raw payload absent or plain hex (binary protocol dump, so no keyword alarm can match); and
     * ignition unknown, or off while the previous known ignition was also off. Ignition-on frames stay relevant
     * because stationary idling may only be reported through heartbeats.
     */
    static boolean canTriggerAlertRules(DeviceFrame f, java.util.function.Supplier<Boolean> previousIgnition) {
        return canTriggerAlertRules(f, previousIgnition, () -> null, () -> null);
    }

    /**
     * Position-less status frames (heartbeats) only need evaluation when they can change an alert state: an alarm,
     * power cut or low battery, a restored supply or recovered battery after a reported cut or low battery, or an
     * ignition change.
     */
    static boolean canTriggerAlertRules(DeviceFrame f, java.util.function.Supplier<Boolean> previousIgnition,
                                        java.util.function.Supplier<Boolean> previousPowerCut,
                                        java.util.function.Supplier<Boolean> previousLowInternalBattery) {
        if (f.latitude() != null || f.longitude() != null || f.speedKph() != null || f.headingDeg() != null || f.odometerM() != null
                || f.fuelLevelPct() != null || f.voltageMv() != null || f.satellites() != null) return true;
        if (Boolean.TRUE.equals(f.powerCut()) || Boolean.FALSE.equals(f.gpsFix())) return true;
        if (f.alarm() != null || Boolean.TRUE.equals(f.lowInternalBattery())) return true;
        if (Boolean.FALSE.equals(f.powerCut()) && Boolean.TRUE.equals(previousPowerCut.get())) return true;
        if (Boolean.FALSE.equals(f.lowInternalBattery()) && Boolean.TRUE.equals(previousLowInternalBattery.get())) return true;
        if (f.rawPayload() != null && !HEX_ONLY.matcher(f.rawPayload()).matches()) return true;
        if (f.ignition() == null) return false;
        if (f.ignition()) return true;
        return !Boolean.FALSE.equals(previousIgnition.get());
    }

    private static Boolean previousFlag(java.util.List<Boolean> rows) {
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Boolean previousIgnition(UUID deviceId, TelemetryEvent current) {
        var rows = telemetryRepository.findPreviousIgnition(deviceId, current.getEventTime(), current.getId(), org.springframework.data.domain.PageRequest.of(0, 1));
        return rows.isEmpty() ? null : rows.get(0);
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

    /** GPS distance between successive valid fixes: parked drift (<25 m while slower than 5 km/h) and jumps implying more than 250 km/h are ignored. */
    static void advanceGpsOdometer(DeviceEntity device, Double lat, Double lon, Double speedKph, Boolean gpsFix, Instant at) {
        if (lat == null || lon == null || at == null || Boolean.FALSE.equals(gpsFix) || (lat == 0d && lon == 0d)
                || Math.abs(lat) > 90 || Math.abs(lon) > 180) return;
        if (device.getGpsOdometerAt() == null || device.getGpsOdometerLat() == null || device.getGpsOdometerLon() == null) {
            if (device.getGpsOdometerM() == null) device.setGpsOdometerM(0L);
            device.setGpsOdometerAnchor(lat, lon, at);
            return;
        }
        if (!at.isAfter(device.getGpsOdometerAt())) return;
        double metres = haversineMetres(device.getGpsOdometerLat(), device.getGpsOdometerLon(), lat, lon);
        double seconds = Math.max(1d, Duration.between(device.getGpsOdometerAt(), at).toMillis() / 1000d);
        if (metres < 25 && (speedKph == null || speedKph < 5)) return;
        if (metres / seconds * 3.6 <= 250) device.setGpsOdometerM((device.getGpsOdometerM() == null ? 0L : device.getGpsOdometerM()) + Math.round(metres));
        device.setGpsOdometerAnchor(lat, lon, at);
    }

    static double haversineMetres(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6_371_000d * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private static Long calibratedOdometer(DeviceEntity device, Long raw) {
        if (raw == null && device != null && !device.hasHardwareOdometer() && device.getGpsOdometerM() != null) raw = device.getGpsOdometerM();
        if (raw == null) return null;
        return Math.max(0L, raw + (device.getOdometerOffsetM() == null ? 0L : device.getOdometerOffsetM()));
    }

    public static TelemetryEventDto toDto(TelemetryEvent e) {
        return new TelemetryEventDto(
                e.getId(), e.getDevice().getId(), e.getDevice().getImei(),
                e.getEventTime(), e.getReceivedAt(),
                e.getLatitude(), e.getLongitude(), e.getAltitudeM(),
                e.getSpeedKph(), e.getHeadingDeg(), e.getAccuracyM(),
                e.getSatellites(), e.getIgnition(), e.getVoltageMv(),
                e.getGsmSignal(), e.getOdometerM(),
                e.getLatitude() != null && e.getLongitude() != null ? e.getEventTime() : null, e.getReceivedAt(),
                e.getPowerCut(), e.getLowInternalBattery()
        );
    }

    /** The report as pushed to live screens, with the same calibrated odometer the latest-telemetry reads return. */
    static TelemetryEventDto toLiveDto(TelemetryEvent e) {
        TelemetryEventDto dto = toDto(e);
        return new TelemetryEventDto(
                dto.id(), dto.deviceId(), dto.imei(), dto.eventTime(), dto.receivedAt(),
                dto.latitude(), dto.longitude(), dto.altitudeM(), dto.speedKph(), dto.headingDeg(),
                dto.accuracyM(), dto.satellites(), dto.ignition(), dto.voltageMv(), dto.gsmSignal(),
                calibratedOdometer(e.getDevice(), e.getOdometerM()),
                dto.positionTime(), dto.lastCommunicationAt(), dto.powerCut(), dto.lowInternalBattery()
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
