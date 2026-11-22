package com.trackpro.reporting;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

/** An account's address book entry for people outside the platform who receive scheduled reports (V70). */
@Entity
@Table(name="report_contacts",uniqueConstraints=@UniqueConstraint(name="uq_report_contact_email",columnNames={"organisation_id","email_key"}))
public class ReportContactEntity {
    @Id @UuidGenerator UUID id;
    @Version long version;
    @Column(name="organisation_id",nullable=false) UUID organisationId;
    @Column(nullable=false,length=200) String name;
    @Column(nullable=false,length=254) String email;
    /** Lower-cased email; unique per account so the same person is never stored twice. */
    @Column(name="email_key",nullable=false,length=254) String emailKey;
    @Column(length=200) String company;
    @Column(name="job_title",length=120) String jobTitle;
    @Column(length=40) String phone;
    UUID createdBy;
    @Column(nullable=false) Instant createdAt=Instant.now();
    @Column(nullable=false) Instant updatedAt=Instant.now();
}
