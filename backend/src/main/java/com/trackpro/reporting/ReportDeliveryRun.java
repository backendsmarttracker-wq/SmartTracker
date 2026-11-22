package com.trackpro.reporting;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name="report_delivery_runs",uniqueConstraints={@UniqueConstraint(name="uq_report_run_planned",columnNames={"schedule_id","planned_at"}),@UniqueConstraint(name="uq_report_run_request",columnNames={"schedule_id","request_key"})})
public class ReportDeliveryRun {
    @Id @UuidGenerator UUID id;
    @Version long version;
    @Column(name="schedule_id",nullable=false) UUID scheduleId;
    @Column(nullable=false) UUID createdBy;
    UUID organisationId;
    @Column(name="planned_at",nullable=false) Instant plannedAt;
    @Column(name="request_key",length=80) String requestKey;
    @Column(nullable=false,length=24) String status="QUEUED";
    @Column(nullable=false,columnDefinition="TEXT") String configurationJson;
    @Column(nullable=false,columnDefinition="TEXT") String deliveredRecipientsJson="[]";
    /** Per-recipient outcome: address, field (TO/CC/BCC), status, provider message id and error (V70). */
    @Column(nullable=false,columnDefinition="TEXT") String deliveryJson="[]";
    @Column(length=1000) String notice;
    Instant nextAttemptAt;
    @Column(length=100) String providerMessageId;
    @Column(nullable=false) int attempts=0;
    Instant startedAt;
    Instant completedAt;
    Instant periodFrom;
    Instant periodTo;
    @Column(length=160) String fileName;
    @Column(length=128) String contentType;
    @Column(length=1000) String error;
    Integer rowCount;
    Integer byteCount;
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARBINARY)
    @Column(columnDefinition="bytea") byte[] content;
    @Column(nullable=false) Instant createdAt=Instant.now();
}
