package com.trackpro.alert.scheduler;

import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.config.AlertThresholds;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.AlertRuleCache;
import com.trackpro.alert.service.AlertService;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled job that checks whether active vehicles have stopped sending telemetry.
 * Fires a DEVICE_OFFLINE alert once per offline episode.
 */
@Component
public class OfflineDeviceScheduler {

    private static final Logger log = LoggerFactory.getLogger(OfflineDeviceScheduler.class);

    private final DeviceRepository deviceRepository;
    private final Optional<AlertRuleCache> cache;
    private final AlertService alertService;
    private final AlertThresholds thresholds;
    private UUID cursor=new UUID(0,0);
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.alert.service.AlertRuleStateStore durableState;
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.licensing.DeviceLicenceGate licences;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.trackpro.alert.service.AlertRuleConfig ruleConfig;

    public OfflineDeviceScheduler(DeviceRepository deviceRepository,
                                  Optional<AlertRuleCache> cache,
                                  AlertService alertService,
                                  AlertThresholds thresholds) {
        this.deviceRepository = deviceRepository;
        this.cache = cache;
        this.alertService = alertService;
        this.thresholds = thresholds;
    }

    @Scheduled(fixedRate = 60000)
    public void checkOfflineDevices() {
        Instant now = Instant.now();
        int defaultThresholdMinutes = thresholds.deviceOffline().thresholdMinutes();
        int escalationMinutes = thresholds.deviceOffline().escalationMinutes();

        List<DeviceEntity> activeDevices = deviceRepository.connectivityBatch(cursor,org.springframework.data.domain.PageRequest.of(0,200));
        if(activeDevices.isEmpty()){cursor=new UUID(0,0);return;}
        var allowed=licences.permitted(activeDevices.stream().map(DeviceEntity::getId).toList(),"control");
        for (DeviceEntity device : activeDevices) {
            UUID deviceId = device.getId();
            cursor=deviceId;if(!allowed.contains(deviceId))continue;
            // Accounts choose the offline threshold per rule; no enabled rule means no offline alert for this vehicle.
            int thresholdMinutes = defaultThresholdMinutes;
            if (ruleConfig != null && device.getOrganisation() != null) {
                if (!ruleConfig.enabled(device, AlertType.DEVICE_OFFLINE)) continue;
                var rule = ruleConfig.threshold(device, AlertType.DEVICE_OFFLINE, "minutes");
                if (rule.isPresent()) thresholdMinutes = (int) Math.ceil(rule.getAsDouble());
            }
            Instant lastSeen = device.getLastCommunicationAt()!=null?device.getLastCommunicationAt():cache.flatMap(c->c.getLastSeen(deviceId)).orElse(device.getCreatedAt());
            if(lastSeen==null)continue;
            String key="offline:"+deviceId+":episode",episode=lastSeen.toString();
            long offlineMinutes = Duration.between(lastSeen, now).toMinutes();

            if (offlineMinutes > thresholdMinutes) {
                if (!episode.equals(durableState.get(key))) {
                    AlertSeverity severity = offlineMinutes > escalationMinutes ? AlertSeverity.HIGH : AlertSeverity.MEDIUM;
                    AlertEvent event = AlertEvent.builder()
                            .deviceId(deviceId)
                            .imei(device.getImei())
                            .orgId(device.getOrganisation() != null ? device.getOrganisation().getId() : null)
                            .alertType(AlertType.DEVICE_OFFLINE)
                            .severity(severity)
                            .message(String.format("Device offline for %d minutes", offlineMinutes))
                            .alertTime(now)
                            .durationSeconds(Duration.between(lastSeen, now).getSeconds())
                            .build();
                    if(alertService.fire(event))durableState.put(key,episode,Duration.ofDays(2));
                }else durableState.put(key,episode,Duration.ofDays(2));
            } else {
                durableState.remove(key);
            }
        }
    }
}
