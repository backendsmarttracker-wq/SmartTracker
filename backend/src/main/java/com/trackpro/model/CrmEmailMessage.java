package com.trackpro.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "crm_email_messages")
public class CrmEmailMessage {
    @Id @UuidGenerator private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "thread_id") private CrmEmailThread thread;
    @Column(unique = true, length = 160) private String providerEmailId;
    @Column(nullable = false, length = 16) private String direction;
    @Column(nullable = false, length = 320) private String fromEmail;
    @Column(nullable = false, length = 320) private String toEmail;
    @Column(columnDefinition = "TEXT") private String ccEmails;
    @Column(columnDefinition = "TEXT") private String bccEmails;
    @Column(columnDefinition = "TEXT") private String attachmentNames;
    @Column(nullable = false, length = 500) private String subject;
    @Column(columnDefinition = "TEXT") private String textBody;
    @Column(columnDefinition = "TEXT") private String htmlBody;
    @Column(nullable = false, length = 32) private String deliveryStatus = "QUEUED";
    @Column(nullable = false) private Instant sentAt = Instant.now();
    @Column(nullable = false) private Instant createdAt = Instant.now();

    public UUID getId() { return id; }
    public CrmEmailThread getThread() { return thread; }
    public void setThread(CrmEmailThread value) { thread = value; }
    public String getProviderEmailId() { return providerEmailId; }
    public void setProviderEmailId(String value) { providerEmailId = value; }
    public String getDirection() { return direction; }
    public void setDirection(String value) { direction = value; }
    public String getFromEmail() { return fromEmail; }
    public void setFromEmail(String value) { fromEmail = value; }
    public String getToEmail() { return toEmail; }
    public void setToEmail(String value) { toEmail = value; }
    public String getCcEmails() { return ccEmails; }
    public void setCcEmails(String value) { ccEmails = value; }
    public String getBccEmails() { return bccEmails; }
    public void setBccEmails(String value) { bccEmails = value; }
    public String getAttachmentNames() { return attachmentNames; }
    public void setAttachmentNames(String value) { attachmentNames = value; }
    public String getSubject() { return subject; }
    public void setSubject(String value) { subject = value; }
    public String getTextBody() { return textBody; }
    public void setTextBody(String value) { textBody = value; }
    public String getHtmlBody() { return htmlBody; }
    public void setHtmlBody(String value) { htmlBody = value; }
    public String getDeliveryStatus() { return deliveryStatus; }
    public void setDeliveryStatus(String value) { deliveryStatus = value; }
    public Instant getSentAt() { return sentAt; }
    public void setSentAt(Instant value) { sentAt = value; }
    public Instant getCreatedAt() { return createdAt; }
}
