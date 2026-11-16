package com.trackpro.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.dto.admin.CrmEmailDtos.ComposeRequest;
import com.trackpro.dto.admin.CrmEmailDtos.AttachmentRequest;
import com.trackpro.dto.admin.CrmEmailDtos.MessageDto;
import com.trackpro.dto.admin.CrmEmailDtos.ReplyRequest;
import com.trackpro.dto.admin.CrmEmailDtos.ThreadDto;
import com.trackpro.dto.admin.CrmEmailDtos.ThreadSummaryDto;
import com.trackpro.exception.NotFoundException;
import com.trackpro.exception.BadRequestException;
import com.trackpro.model.CrmEmailMessage;
import com.trackpro.model.CrmEmailThread;
import com.trackpro.repository.CrmEmailMessageRepository;
import com.trackpro.repository.CrmEmailThreadRepository;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
public class CrmEmailService {
    private static final int MAX_ATTACHMENT_BYTES = 10 * 1024 * 1024;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "pdf", "doc", "docx", "xls", "xlsx", "csv", "txt", "png", "jpg", "jpeg");
    private final CrmEmailThreadRepository threads;
    private final CrmEmailMessageRepository messages;
    private final ResendEmailClient resend;
    private final CrmEmailTemplate template;

    public CrmEmailService(CrmEmailThreadRepository threads, CrmEmailMessageRepository messages,
                           ResendEmailClient resend, CrmEmailTemplate template) {
        this.threads = threads;
        this.messages = messages;
        this.resend = resend;
        this.template = template;
    }

    public Page<ThreadSummaryDto> list(String query, Pageable pageable) {
        Page<CrmEmailThread> result = query == null || query.isBlank() ? threads.findAll(pageable)
                : threads.findByContactEmailContainingIgnoreCaseOrSubjectContainingIgnoreCase(query, query, pageable);
        return result.map(this::summary);
    }

    public ThreadDto get(UUID id) {
        CrmEmailThread thread = requireThread(id);
        return detail(thread);
    }

    @Transactional
    public ThreadDto compose(ComposeRequest request) {
        Instant now = Instant.now();
        CrmEmailThread thread = new CrmEmailThread();
        thread.setContactEmail(request.to().trim().toLowerCase(Locale.ROOT));
        thread.setContactName(blankToNull(request.contactName()));
        thread.setSubject(request.subject().trim());
        thread.setLatestMessageAt(now);
        thread = threads.save(thread);
        saveOutbound(thread, request.subject().trim(), request.message().trim(),
                addresses(request.cc()), addresses(request.bcc()), attachments(request.attachments()), now);
        return detail(thread);
    }

    @Transactional
    public ThreadDto reply(UUID id, ReplyRequest request) {
        CrmEmailThread thread = requireThread(id);
        String subject = thread.getSubject().toLowerCase(Locale.ROOT).startsWith("re:")
                ? thread.getSubject() : "Re: " + thread.getSubject();
        Instant now = Instant.now();
        saveOutbound(thread, subject, request.message().trim(),
                addresses(request.cc()), addresses(request.bcc()), attachments(request.attachments()), now);
        thread.setLatestMessageAt(now);
        thread.setUpdatedAt(now);
        threads.save(thread);
        return detail(thread);
    }

    @Transactional
    public void receive(String providerId, JsonNode webhookData) {
        if (providerId == null || providerId.isBlank() || messages.existsByProviderEmailId(providerId)) return;
        JsonNode email = resend.receivedEmail(providerId);
        if (email == null || email.isMissingNode()) email = webhookData;
        String from = address(text(email, "from", text(webhookData, "from", "unknown@unknown.invalid")));
        String subject = text(email, "subject", text(webhookData, "subject", "No subject"));
        String normalizedSubject = subject.replaceFirst("(?i)^(re|fwd):\\s*", "").trim();
        CrmEmailThread thread = threads.findFirstByContactEmailIgnoreCaseAndSubjectIgnoreCaseOrderByLatestMessageAtDesc(from, normalizedSubject)
                .orElseGet(() -> {
                    CrmEmailThread created = new CrmEmailThread();
                    created.setContactEmail(from);
                    created.setSubject(normalizedSubject);
                    return threads.save(created);
                });
        Instant receivedAt = instant(email, "created_at");
        CrmEmailMessage message = new CrmEmailMessage();
        message.setThread(thread);
        message.setProviderEmailId(providerId);
        message.setDirection("INBOUND");
        message.setFromEmail(from);
        message.setToEmail(firstAddress(email.path("to"), resend.properties().fromEmail()));
        message.setCcEmails(joinAddresses(jsonAddresses(email.path("cc"))));
        message.setBccEmails(joinAddresses(jsonAddresses(email.path("bcc"))));
        message.setAttachmentNames(joinAddresses(jsonAttachmentNames(email.path("attachments"))));
        message.setSubject(subject);
        message.setTextBody(text(email, "text", null));
        message.setHtmlBody(text(email, "html", null));
        message.setDeliveryStatus("RECEIVED");
        message.setSentAt(receivedAt);
        messages.save(message);
        thread.setLatestMessageAt(receivedAt);
        thread.setUpdatedAt(Instant.now());
        threads.save(thread);
    }

    @Transactional
    public void updateDelivery(String providerId, String status) {
        messages.findByProviderEmailId(providerId).ifPresent(message -> {
            message.setDeliveryStatus(status.toUpperCase(Locale.ROOT).replace('.', '_'));
            messages.save(message);
        });
    }

    private void saveOutbound(CrmEmailThread thread, String subject, String text,
                              List<String> cc, List<String> bcc, List<ResendEmailClient.Attachment> attachments,
                              Instant sentAt) {
        String html = template.render(text);
        String providerId = resend.send(thread.getContactEmail(), cc, bcc, attachments, subject, html, text);
        CrmEmailMessage message = new CrmEmailMessage();
        message.setThread(thread);
        message.setProviderEmailId(providerId);
        message.setDirection("OUTBOUND");
        message.setFromEmail(resend.properties().fromEmail());
        message.setToEmail(thread.getContactEmail());
        message.setCcEmails(joinAddresses(cc));
        message.setBccEmails(joinAddresses(bcc));
        message.setAttachmentNames(joinAddresses(attachments.stream().map(ResendEmailClient.Attachment::filename).toList()));
        message.setSubject(subject);
        message.setTextBody(text);
        message.setHtmlBody(html);
        message.setDeliveryStatus("SENT");
        message.setSentAt(sentAt);
        messages.save(message);
    }

    private CrmEmailThread requireThread(UUID id) {
        return threads.findById(id).orElseThrow(() -> new NotFoundException("Email thread not found"));
    }

    private ThreadDto detail(CrmEmailThread thread) {
        List<MessageDto> items = messages.findByThreadIdOrderBySentAtAsc(thread.getId()).stream().map(this::message).toList();
        return new ThreadDto(thread.getId(), thread.getContactEmail(), thread.getContactName(), thread.getSubject(),
                thread.getStatus(), thread.getLatestMessageAt(), items);
    }

    private ThreadSummaryDto summary(CrmEmailThread thread) {
        return new ThreadSummaryDto(thread.getId(), thread.getContactEmail(), thread.getContactName(),
                thread.getSubject(), thread.getStatus(), thread.getLatestMessageAt());
    }

    private MessageDto message(CrmEmailMessage message) {
        return new MessageDto(message.getId(), message.getProviderEmailId(), message.getDirection(),
                message.getFromEmail(), message.getToEmail(), splitAddresses(message.getCcEmails()),
                splitAddresses(message.getBccEmails()), message.getSubject(), message.getTextBody(),
                message.getHtmlBody(), splitAddresses(message.getAttachmentNames()),
                message.getDeliveryStatus(), message.getSentAt());
    }

    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private static String text(JsonNode node, String field, String fallback) {
        return node != null && node.hasNonNull(field) && !node.path(field).asText().isBlank() ? node.path(field).asText() : fallback;
    }
    private static Instant instant(JsonNode node, String field) {
        try { return Instant.parse(node.path(field).asText()); } catch (Exception ignored) { return Instant.now(); }
    }
    private static String firstAddress(JsonNode node, String fallback) {
        if (node.isArray() && !node.isEmpty()) return address(node.get(0).asText(fallback));
        return node.isTextual() ? address(node.asText(fallback)) : address(fallback);
    }
    private static String address(String value) {
        if (value == null) return null;
        int start = value.lastIndexOf('<');
        int end = value.lastIndexOf('>');
        String address = start >= 0 && end > start ? value.substring(start + 1, end) : value;
        return address.trim().toLowerCase(Locale.ROOT);
    }
    private static List<String> addresses(List<String> values) {
        if (values == null) return List.of();
        return values.stream().filter(value -> value != null && !value.isBlank())
                .map(CrmEmailService::address).distinct().toList();
    }
    private static List<String> jsonAddresses(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return List.of();
        if (node.isArray()) {
            java.util.ArrayList<String> values = new java.util.ArrayList<>();
            node.forEach(value -> values.add(address(value.asText())));
            return values;
        }
        return List.of(address(node.asText()));
    }
    private static String joinAddresses(List<String> values) {
        return values == null || values.isEmpty() ? null : String.join(",", values);
    }
    private static List<String> splitAddresses(String value) {
        return value == null || value.isBlank() ? List.of() : List.of(value.split(","));
    }
    private static List<ResendEmailClient.Attachment> attachments(List<AttachmentRequest> values) {
        if (values == null) return List.of();
        int totalBytes = 0;
        java.util.ArrayList<ResendEmailClient.Attachment> result = new java.util.ArrayList<>();
        for (AttachmentRequest value : values) {
            String filename = safeFilename(value.filename());
            String extension = filename.contains(".") ? filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
            if (!ALLOWED_EXTENSIONS.contains(extension)) throw new BadRequestException("Unsupported attachment type: " + filename);
            byte[] decoded;
            try { decoded = Base64.getDecoder().decode(value.content()); }
            catch (IllegalArgumentException exception) { throw new BadRequestException("Invalid attachment content: " + filename); }
            totalBytes += decoded.length;
            if (totalBytes > MAX_ATTACHMENT_BYTES) throw new BadRequestException("Attachments exceed the 10 MB limit");
            String contentType = value.contentType() == null || value.contentType().isBlank()
                    ? "application/octet-stream" : value.contentType();
            result.add(new ResendEmailClient.Attachment(filename, contentType, value.content()));
        }
        return result;
    }
    private static String safeFilename(String value) {
        String filename = value == null ? "" : value.replace('\\', '/');
        filename = filename.substring(filename.lastIndexOf('/') + 1).trim();
        if (filename.isBlank() || filename.length() > 255) throw new BadRequestException("Invalid attachment filename");
        return filename;
    }
    private static List<String> jsonAttachmentNames(JsonNode node) {
        if (node == null || !node.isArray()) return List.of();
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        node.forEach(item -> {
            String filename = item.path("filename").asText("").trim();
            if (!filename.isBlank()) names.add(filename);
        });
        return names;
    }
}
