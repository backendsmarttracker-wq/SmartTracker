package com.trackpro.repository;

import com.trackpro.model.SmsAuditLog;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SmsAuditLogRepository extends JpaRepository<SmsAuditLog, UUID> {
    @Query("SELECT s FROM SmsAuditLog s WHERE ((s.relatedImei IN :imeis AND EXISTS(SELECT d.id FROM DeviceEntity d WHERE d.imei=s.relatedImei AND (d.dataVisibleFrom IS NULL OR s.sentAt>=d.dataVisibleFrom))) OR (:platform=true AND (s.relatedImei IS NULL OR trim(s.relatedImei)=''))) AND s.sentAt>=:from AND s.sentAt<:to ORDER BY s.sentAt DESC,s.id")
    List<SmsAuditLog> findForReport(@Param("imeis") List<String> imeis,@Param("platform") boolean platform,@Param("from") Instant from,@Param("to") Instant to,org.springframework.data.domain.Pageable pageable);
    List<SmsAuditLog> findByRelatedImeiInAndSentAtGreaterThanEqualAndSentAtLessThanOrderBySentAtDesc(List<String> imeis, Instant from, Instant to);
    List<SmsAuditLog> findBySentAtGreaterThanEqualAndSentAtLessThanOrderBySentAtDesc(Instant from, Instant to);

    @Query("""
            SELECT s FROM SmsAuditLog s
            WHERE s.direction = 'OUTBOUND'
              AND s.messageId IS NOT NULL
              AND s.status IN ('SENT', 'PENDING')
              AND s.sentAt >= :since
            """)
    List<SmsAuditLog> findDeliveryChecksDue(@Param("since") Instant since);
}
