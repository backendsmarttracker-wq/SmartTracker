package com.trackpro.service;

import com.trackpro.dto.alert.AlertNotificationSettingDto;
import com.trackpro.dto.alert.AlertNotificationSettingRequest;
import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.exception.UnauthorizedException;
import com.trackpro.model.AlertNotificationSetting;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.AlertNotificationSettingRepository;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import jakarta.transaction.Transactional;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class AlertNotificationSettingService {
    private final AlertNotificationSettingRepository settingRepository;
    private final DeviceDirectoryService directory;
    private final UserRepository userRepository;

    public AlertNotificationSettingService(
            AlertNotificationSettingRepository settingRepository,
            DeviceDirectoryService directory,
            UserRepository userRepository
    ) {
        this.settingRepository = settingRepository;
        this.directory = directory;
        this.userRepository = userRepository;
    }

    @org.springframework.transaction.annotation.Transactional(readOnly=true)
    public List<AlertNotificationSettingDto> listMine() {
        UUID userId = requireUserId();
        return settingRepository.findByUserIdOrderByAlertTitleAsc(userId).stream()
                .map(this::toDto)
                .toList();
    }

    @org.springframework.transaction.annotation.Transactional(readOnly=true)
    public AlertNotificationSettingDto getMine(String alertKey) {
        UUID userId = requireUserId();
        return settingRepository.findByUserIdAndAlertKey(userId, cleanAlertKey(alertKey))
                .map(this::toDto)
                .orElseThrow(() -> new NotFoundException("Alert setting not found"));
    }

    @Transactional
    public AlertNotificationSettingDto saveMine(String alertKey, AlertNotificationSettingRequest req) {
        UUID userId = requireUserId();
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        String key = cleanAlertKey(alertKey);

        AlertNotificationSetting setting = settingRepository.findByUserIdAndAlertKey(userId, key)
                .orElseGet(AlertNotificationSetting::new);
        setting.setUser(user);
        setting.setAlertKey(key);
        setting.setAlertTitle(clean(req.alertTitle(), "Alert"));
        setting.setSubUserName(clean(req.subUserName(), "all"));
        setting.setVehicleGroupName(clean(req.vehicleGroupName(), "all"));
        setting.setVehicleIds(validateVehicles(user, req.vehicleIds()));
        setting.setWebNotifications(req.webNotifications());
        setting.setSoundEnabled(req.sound());
        setting.setMobileAppNotifications(req.mobileAppNotifications());
        setting.setEmailNotifications(req.emailNotifications());
        setting.setTripsOnly(req.tripsOnly());

        return toDto(settingRepository.save(setting));
    }

    private UUID requireUserId() {
        UUID userId = CurrentUser.userId();
        if (userId == null) throw new UnauthorizedException("Authentication required");
        return userId;
    }

    private String cleanAlertKey(String alertKey) {
        String value = clean(alertKey, "");
        if (value.isBlank() || value.length() > 80) {
            throw new BadRequestException("Invalid alert key");
        }
        return value;
    }

    private String clean(String value, String fallback) {
        String cleaned = value == null ? fallback : value.trim();
        return cleaned.isBlank() ? fallback : cleaned;
    }

    private Set<UUID> validateVehicles(UserEntity user, List<UUID> vehicleIds) {
        Set<UUID> unique = new LinkedHashSet<>();
        if (vehicleIds == null) return unique;

        if(vehicleIds.size()>200)throw new BadRequestException("Choose at most 200 vehicles");

        for (UUID vehicleId : vehicleIds) {
            if (vehicleId == null || unique.contains(vehicleId)) continue;
            directory.require(vehicleId,com.trackpro.security.PlatformCapability.DEVICE_READ);
            unique.add(vehicleId);
        }
        return unique;
    }

    private AlertNotificationSettingDto toDto(AlertNotificationSetting setting) {
        return new AlertNotificationSettingDto(
                setting.getId(),
                setting.getAlertKey(),
                setting.getAlertTitle(),
                setting.getSubUserName(),
                setting.getVehicleGroupName(),
                List.copyOf(setting.getVehicleIds()),
                setting.isWebNotifications(),
                setting.isSoundEnabled(),
                setting.isMobileAppNotifications(),
                setting.isEmailNotifications(),
                setting.isTripsOnly(),
                setting.getCreatedAt(),
                setting.getUpdatedAt()
        );
    }
}
