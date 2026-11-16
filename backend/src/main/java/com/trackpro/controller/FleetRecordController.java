package com.trackpro.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.FleetRecord;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.FleetRecordRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import jakarta.transaction.Transactional;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/fleet-records")
public class FleetRecordController {
    private static final Set<String> TYPES = Set.of(
            "VEHICLE_GROUP", "TRIP_SCHEDULE", "REPORT_SCHEDULE", "MAINTENANCE_SCHEDULE",
            "BRANDING", "PREFERENCES", "SUPPORT_TICKET", "AUDIT");

    private final FleetRecordRepository records;
    private final UserRepository users;
    private final ObjectMapper mapper;

    public FleetRecordController(FleetRecordRepository records, UserRepository users, ObjectMapper mapper) {
        this.records = records;
        this.users = users;
        this.mapper = mapper;
    }

    @GetMapping("/{type}")
    public List<RecordDto> list(@PathVariable String type) {
        String normalized = normalize(type);
        UserEntity user = user();
        List<FleetRecord> result = user.getOrganisation() == null
                ? records.findByOrganisationIsNullAndCreatedByIdAndRecordTypeOrderByUpdatedAtDesc(user.getId(), normalized)
                : records.findByOrganisationIdAndRecordTypeOrderByUpdatedAtDesc(user.getOrganisation().getId(), normalized);
        return result.stream().map(this::dto).toList();
    }

    @PostMapping("/{type}")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public RecordDto create(@PathVariable String type, @RequestBody RecordRequest request) {
        String normalized = normalize(type);
        if (request.name() == null || request.name().isBlank()) throw new BadRequestException("Name is required");
        UserEntity user = user();
        FleetRecord record = new FleetRecord();
        record.setRecordType(normalized);
        record.setName(request.name().trim());
        record.setPayload(json(request.payload()));
        record.setActive(request.active() == null || request.active());
        record.setOrganisation(user.getOrganisation());
        record.setCreatedBy(user);
        FleetRecord saved = records.save(record);
        audit(user, "CREATE", normalized, saved.getId(), saved.getName());
        return dto(saved);
    }

    @PutMapping("/{type}/{id}")
    @Transactional
    public RecordDto update(@PathVariable String type, @PathVariable UUID id, @RequestBody RecordRequest request) {
        String normalized = normalize(type);
        FleetRecord record = owned(id);
        if (!record.getRecordType().equals(normalized)) throw new NotFoundException("Record not found");
        if (request.name() != null && !request.name().isBlank()) record.setName(request.name().trim());
        if (request.payload() != null) record.setPayload(json(request.payload()));
        if (request.active() != null) record.setActive(request.active());
        FleetRecord saved = records.save(record);
        audit(user(), "UPDATE", normalized, saved.getId(), saved.getName());
        return dto(saved);
    }

    @DeleteMapping("/{type}/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void delete(@PathVariable String type, @PathVariable UUID id) {
        FleetRecord record = owned(id);
        if (!record.getRecordType().equals(normalize(type))) throw new NotFoundException("Record not found");
        records.delete(record);
        audit(user(), "DELETE", record.getRecordType(), record.getId(), record.getName());
    }

    private UserEntity user() {
        return users.findById(CurrentUser.userId()).orElseThrow(() -> new NotFoundException("User not found"));
    }

    private FleetRecord owned(UUID id) {
        UserEntity user = user();
        return (user.getOrganisation() == null
                ? records.findByIdAndCreatedById(id, user.getId())
                : records.findByIdAndOrganisationId(id, user.getOrganisation().getId()))
                .orElseThrow(() -> new NotFoundException("Record not found"));
    }

    private String normalize(String type) {
        String value = type.toUpperCase().replace('-', '_');
        if (!TYPES.contains(value)) throw new BadRequestException("Unsupported record type");
        return value;
    }

    private String json(JsonNode payload) {
        try { return mapper.writeValueAsString(payload == null ? mapper.createObjectNode() : payload); }
        catch (Exception error) { throw new BadRequestException("Invalid payload"); }
    }

    private RecordDto dto(FleetRecord record) {
        try {
            return new RecordDto(record.getId(), record.getRecordType(), record.getName(),
                    mapper.readTree(record.getPayload()), record.isActive(), record.getCreatedAt(), record.getUpdatedAt());
        } catch (Exception error) {
            return new RecordDto(record.getId(), record.getRecordType(), record.getName(),
                    mapper.createObjectNode(), record.isActive(), record.getCreatedAt(), record.getUpdatedAt());
        }
    }

    private void audit(UserEntity user, String action, String resourceType, UUID resourceId, String resourceName) {
        if ("AUDIT".equals(resourceType)) return;
        FleetRecord audit = new FleetRecord();
        audit.setRecordType("AUDIT");
        audit.setName(action + " " + resourceName);
        audit.setPayload(json(mapper.valueToTree(Map.of("action", action, "resourceType", resourceType,
                "resourceId", resourceId.toString(), "userId", user.getId().toString()))));
        audit.setOrganisation(user.getOrganisation());
        audit.setCreatedBy(user);
        records.save(audit);
    }

    public record RecordRequest(String name, JsonNode payload, Boolean active) {}
    public record RecordDto(UUID id, String type, String name, JsonNode payload, boolean active,
                            java.time.Instant createdAt, java.time.Instant updatedAt) {}
}
