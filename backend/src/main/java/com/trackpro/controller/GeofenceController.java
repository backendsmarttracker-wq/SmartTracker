package com.trackpro.controller;

import com.trackpro.exception.NotFoundException;
import com.trackpro.model.GeofenceEntity;
import com.trackpro.model.GeofenceEntity.GeofenceSeverity;
import com.trackpro.model.GeofenceEntity.GeofenceType;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.repository.GeofenceRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.geofence.GeofenceGeometry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/geofences")
public class GeofenceController {

    private final GeofenceRepository geofenceRepo;
    private final UserRepository     userRepo;
    private final ObjectMapper mapper;

    public GeofenceController(GeofenceRepository geofenceRepo, UserRepository userRepo, ObjectMapper mapper) {
        this.geofenceRepo = geofenceRepo;
        this.userRepo = userRepo;
        this.mapper = mapper;
    }

    @GetMapping
    public List<GeofenceDto> list() {
        UUID orgId = currentOrgId();
        List<GeofenceEntity> entities = orgId != null
                ? geofenceRepo.findByOrganisationIdOrderByCreatedAtDesc(orgId)
                : List.of();
        return entities.stream().map(GeofenceController::toDto).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public GeofenceDto create(@Valid @RequestBody GeofenceRequest req) {
        var user = userRepo.findById(CurrentUser.userId())
                .orElseThrow(() -> new NotFoundException("User not found"));
        OrganisationEntity org = user.getOrganisation();
        if (org == null) throw new com.trackpro.exception.BadRequestException("User must belong to an organisation to create geofences");

        var g = new GeofenceEntity();
        g.setOrganisation(org);
        apply(g, req);
        return toDto(geofenceRepo.save(g));
    }

    @PutMapping("/{id}")
    @Transactional
    public GeofenceDto update(@PathVariable UUID id, @Valid @RequestBody GeofenceRequest req) {
        var g = findMine(id);
        apply(g, req);
        return toDto(geofenceRepo.save(g));
    }

    private void apply(GeofenceEntity g, GeofenceRequest req) {
        g.setName(req.name().trim());
        g.setGeofenceType(GeofenceType.valueOf(req.geofenceType().toUpperCase()));
        g.setSeverity(req.severity() != null ? GeofenceSeverity.valueOf(req.severity().toUpperCase()) : GeofenceSeverity.LOW);
        if (g.getGeofenceType() == GeofenceType.CIRCLE) {
            if (req.centerLat() == null || req.centerLng() == null || req.radiusM() == null
                    || !Double.isFinite(req.centerLat()) || !Double.isFinite(req.centerLng()) || !Double.isFinite(req.radiusM())
                    || Math.abs(req.centerLat()) > 90 || Math.abs(req.centerLng()) > 180 || req.radiusM() < 20 || req.radiusM() > 50000)
                throw new InvalidShape("Choose a centre within latitude/longitude bounds and a radius between 20 m and 50 km.");
            g.setCenterLat(req.centerLat()); g.setCenterLng(req.centerLng()); g.setRadiusM(req.radiusM());
            g.setGeometryJson("{\"type\":\"Point\",\"coordinates\":[" + req.centerLng() + "," + req.centerLat() + "]}");
        } else {
            try {
                var polygon = GeofenceGeometry.polygon(mapper, req.geometryJson());
                g.setGeometryJson(GeofenceGeometry.json(mapper, polygon));
                g.setCenterLat(polygon.getCentroid().getY()); g.setCenterLng(polygon.getCentroid().getX()); g.setRadiusM(null);
            } catch (IllegalArgumentException ex) { throw new InvalidShape(ex.getMessage()); }
        }
        g.setLocation(blankToNull(req.location()));
        g.setCategory(blankToNull(req.category()));
        g.setTagsJson(blankToNull(req.tagsJson()));
        g.setColor(blankToNull(req.color()));
        if (req.active() != null) g.setActive(req.active());
    }

    private static class InvalidShape extends RuntimeException {
        InvalidShape(String message) { super(message); }
    }

    @ExceptionHandler(InvalidShape.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public java.util.Map<String, Object> invalidShape(InvalidShape ex) {
        return java.util.Map.of("message", ex.getMessage(), "details", List.of(ex.getMessage()));
    }

    @PatchMapping("/{id}/active")
    @Transactional
    public GeofenceDto setActive(@PathVariable UUID id, @RequestBody java.util.Map<String, Boolean> body) {
        var g = findMine(id);
        g.setActive(body.getOrDefault("active", true));
        return toDto(geofenceRepo.save(g));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        geofenceRepo.delete(findMine(id));
    }

    private UUID currentOrgId() {
        return userRepo.findById(CurrentUser.userId())
                .map(u -> u.getOrganisation() != null ? u.getOrganisation().getId() : null)
                .orElse(null);
    }

    private GeofenceEntity findMine(UUID id) {
        UUID orgId = currentOrgId();
        if (orgId == null) throw new NotFoundException("Geofence not found");
        var geofence = geofenceRepo.findById(id).orElseThrow(() -> new NotFoundException("Geofence not found"));
        UUID geofenceOrgId = geofence.getOrganisation() != null ? geofence.getOrganisation().getId() : null;
        if (!orgId.equals(geofenceOrgId)) throw new NotFoundException("Geofence not found");
        return geofence;
    }

    private static GeofenceDto toDto(GeofenceEntity g) {
        return new GeofenceDto(
                g.getId(), g.getName(),
                g.getGeofenceType().name(), g.getSeverity().name(),
                g.getGeometryJson(), g.getCenterLat(), g.getCenterLng(),
                g.getRadiusM(), g.getLocation(), g.getCategory(), g.getTagsJson(),
                g.isActive(), g.getCreatedAt(), g.getUpdatedAt(), g.getColor());
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim();
    }

    public record GeofenceRequest(
            @NotBlank @Size(max = 200) String name,
            @NotBlank @Pattern(regexp = "(?i)CIRCLE|POLYGON") String geofenceType,
            @Pattern(regexp = "(?i)LOW|MEDIUM|HIGH") String severity,
            @Size(max = 150000) String geometryJson,
            Double centerLat, Double centerLng, Double radiusM,
            @Size(max = 500) String location, @Size(max = 120) String category, @Size(max = 10000) String tagsJson,
            @Pattern(regexp = "#[a-fA-F0-9]{6}") String color, Boolean active) {}

    public record GeofenceDto(
            UUID id, String name, String geofenceType, String severity,
            String geometryJson, Double centerLat, Double centerLng,
            Double radiusM, String location, String category, String tagsJson,
            boolean active, Instant createdAt, Instant updatedAt, String color) {}
}
