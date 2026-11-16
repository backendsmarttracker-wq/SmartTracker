package com.trackpro.dto.admin;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class CrmEmailDtos {
    private CrmEmailDtos() { }

    public record ComposeRequest(@NotBlank @Email String to, String contactName,
                                 @Size(max = 50) List<@Email String> cc,
                                 @Size(max = 50) List<@Email String> bcc,
                                 @Size(max = 5) List<AttachmentRequest> attachments,
                                 @NotBlank String subject, @NotBlank String message) { }
    public record ReplyRequest(@Size(max = 50) List<@Email String> cc,
                               @Size(max = 50) List<@Email String> bcc,
                               @Size(max = 5) List<AttachmentRequest> attachments,
                               @NotBlank String message) { }
    public record AttachmentRequest(@NotBlank String filename, String contentType, @NotBlank String content) { }
    public record MessageDto(UUID id, String providerEmailId, String direction, String from, String to,
                             List<String> cc, List<String> bcc, String subject, String textBody,
                             String htmlBody, List<String> attachments, String deliveryStatus, Instant sentAt) { }
    public record ThreadSummaryDto(UUID id, String contactEmail, String contactName, String subject,
                                   String status, Instant latestMessageAt) { }
    public record ThreadDto(UUID id, String contactEmail, String contactName, String subject, String status,
                            Instant latestMessageAt, List<MessageDto> messages) { }
}
