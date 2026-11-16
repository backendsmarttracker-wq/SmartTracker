package com.trackpro.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "crm_email_threads")
public class CrmEmailThread {
    @Id @UuidGenerator private UUID id;
    @Column(nullable = false, length = 320) private String contactEmail;
    @Column(length = 160) private String contactName;
    @Column(nullable = false, length = 500) private String subject;
    @Column(nullable = false, length = 24) private String status = "OPEN";
    @Column(nullable = false) private Instant latestMessageAt = Instant.now();
    @Column(nullable = false) private Instant createdAt = Instant.now();
    @Column(nullable = false) private Instant updatedAt = Instant.now();

    public UUID getId() { return id; }
    public String getContactEmail() { return contactEmail; }
    public void setContactEmail(String value) { contactEmail = value; }
    public String getContactName() { return contactName; }
    public void setContactName(String value) { contactName = value; }
    public String getSubject() { return subject; }
    public void setSubject(String value) { subject = value; }
    public String getStatus() { return status; }
    public void setStatus(String value) { status = value; }
    public Instant getLatestMessageAt() { return latestMessageAt; }
    public void setLatestMessageAt(Instant value) { latestMessageAt = value; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }
}
