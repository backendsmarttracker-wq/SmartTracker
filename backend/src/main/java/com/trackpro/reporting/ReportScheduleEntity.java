package com.trackpro.reporting;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name="report_schedules")
public class ReportScheduleEntity {
    @Id @UuidGenerator UUID id;
    @Version long version;
    @Column(nullable=false,length=200) String name;
    @Column(nullable=false,length=16) String area;
    @Column(nullable=false,length=64) String reportKind;
    @Column(nullable=false,length=16) String frequency;
    @Column(nullable=false,length=64) String timeZone;
    @Column(nullable=false,length=16) String localTime;
    @Column(nullable=false) int anchorDay;
    @Column(nullable=false) int periodDays;
    @Column(nullable=false,length=8) String format;
    @Column(nullable=false,length=16) String channel;
    /** Legacy single list, kept equal to To so an application rollback still delivers (V70). */
    @Column(nullable=false,columnDefinition="TEXT") String recipientsJson="[]";
    @Column(name="to_json",nullable=false,columnDefinition="TEXT") String toJson="[]";
    @Column(name="cc_json",nullable=false,columnDefinition="TEXT") String ccJson="[]";
    @Column(name="bcc_json",nullable=false,columnDefinition="TEXT") String bccJson="[]";
    @Column(columnDefinition="TEXT") String organisationIdsJson;
    UUID organisationId;
    @Column(nullable=false) UUID createdBy;
    @Column(unique=true) UUID legacyRecordId;
    @Column(nullable=false) boolean active=true;
    Instant nextRunAt;
    Instant lastRunAt;
    @Column(length=24) String lastStatus;
    Instant deletedAt;
    @Column(nullable=false) Instant createdAt=Instant.now();
    @Column(nullable=false) Instant updatedAt=Instant.now();
}
