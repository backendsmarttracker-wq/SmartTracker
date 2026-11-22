package com.trackpro.reporting;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface ReportScheduleRepository extends JpaRepository<ReportScheduleEntity,UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ReportScheduleEntity s where s.id=:id")
    Optional<ReportScheduleEntity> locked(@Param("id") UUID id);
    @Query("select s from ReportScheduleEntity s where s.deletedAt is null and s.area=:area and (:root=true or s.organisationId=:orgId or (s.organisationId is null and s.createdBy=:userId)) and (:search='' or lower(s.name) like concat('%',lower(:search),'%')) and (:status='' or (:status='ACTIVE' and s.active=true) or (:status='PAUSED' and s.active=false and s.nextRunAt is not null) or (:status='COMPLETED' and s.active=false and s.nextRunAt is null) or (:status='FAILED' and s.lastStatus='FAILED') or (:status='PARTIAL' and s.lastStatus='PARTIAL'))")
    Page<ReportScheduleEntity> scoped(@Param("area") String area,@Param("root") boolean root,@Param("orgId") UUID orgId,@Param("userId") UUID userId,@Param("search") String search,@Param("status") String status,Pageable pageable);
    List<ReportScheduleEntity> findByDeletedAtIsNullAndActiveTrueAndNextRunAtLessThanEqualOrderByNextRunAtAsc(Instant now,Pageable pageable);
}
