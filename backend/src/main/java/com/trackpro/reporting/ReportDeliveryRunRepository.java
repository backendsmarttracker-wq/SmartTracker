package com.trackpro.reporting;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface ReportDeliveryRunRepository extends JpaRepository<ReportDeliveryRun,UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ReportDeliveryRun r where r.id=:id")
    Optional<ReportDeliveryRun> locked(@Param("id") UUID id);
    Optional<ReportDeliveryRun> findByScheduleIdAndRequestKey(UUID scheduleId,String key);
    boolean existsByScheduleIdAndStatusIn(UUID scheduleId,List<String> states);
    boolean existsByIdAndAttemptsAndStatus(UUID id,int attempts,String status);
    List<ReportDeliveryRun> findByScheduleIdAndStatusIn(UUID scheduleId,List<String> states);
    interface Summary {UUID getId();UUID getScheduleId();Instant getPlannedAt();String getStatus();int getAttempts();Instant getStartedAt();Instant getCompletedAt();Instant getPeriodFrom();Instant getPeriodTo();String getFileName();Integer getRowCount();Integer getBytes();String getError();String getNotice();String getDeliveryJson();Instant getNextAttemptAt();}
    @Query("select r.id as id,r.scheduleId as scheduleId,r.plannedAt as plannedAt,r.status as status,r.attempts as attempts,r.startedAt as startedAt,r.completedAt as completedAt,r.periodFrom as periodFrom,r.periodTo as periodTo,r.fileName as fileName,r.rowCount as rowCount,r.byteCount as bytes,r.error as error,r.notice as notice,r.deliveryJson as deliveryJson,r.nextAttemptAt as nextAttemptAt from ReportDeliveryRun r where r.scheduleId=:scheduleId order by r.createdAt desc")
    Page<Summary> history(@Param("scheduleId") UUID scheduleId,Pageable pageable);
    @Query("select r.scheduleId from ReportDeliveryRun r where r.id=:id")
    Optional<UUID> scheduleId(@Param("id") UUID id);
    @Query("select r.id from ReportDeliveryRun r where (r.status='QUEUED' and (r.nextAttemptAt is null or r.nextAttemptAt<=:now)) or (r.status='RUNNING' and r.startedAt<:abandonedBefore) order by r.createdAt asc")
    List<UUID> pending(@Param("abandonedBefore") Instant abandonedBefore,@Param("now") Instant now,Pageable pageable);
    Optional<ReportDeliveryRun> findFirstByProviderMessageId(String providerMessageId);
}
