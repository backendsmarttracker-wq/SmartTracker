package com.trackpro.repository;

import com.trackpro.model.AlertNotificationSetting;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AlertNotificationSettingRepository extends JpaRepository<AlertNotificationSetting, UUID> {
    List<AlertNotificationSetting> findByUserIdOrderByAlertTitleAsc(UUID userId);
    Optional<AlertNotificationSetting> findByUserIdAndAlertKey(UUID userId, String alertKey);
}
