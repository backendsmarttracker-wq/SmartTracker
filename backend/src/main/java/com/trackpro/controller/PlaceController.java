package com.trackpro.controller;

import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.PlaceEntity;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.repository.PlaceRepository;
import com.trackpro.security.ManagedAccounts;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Places (points of interest). Each belongs to one account; platform administrators can work in any account. */
@RestController @RequestMapping("/api/v1/places")
public class PlaceController {
    private final PlaceRepository places;
    private final ManagedAccounts managed;
    private final OrganisationRepository accounts;
    public PlaceController(PlaceRepository places, ManagedAccounts managed, OrganisationRepository accounts) { this.places = places; this.managed = managed; this.accounts = accounts; }

    private PlaceEntity readable(UUID id) {
        var place = places.findById(id).orElseThrow(() -> new NotFoundException("Place not found"));
        if (!managed.canRead(place.getOrganisationId())) throw new NotFoundException("Place not found");
        return place;
    }
    private PlaceEntity writable(UUID id) {
        var place = readable(id);
        managed.requireWritable(place.getOrganisationId());
        return place;
    }

    @GetMapping public List<PlaceDto> list(@RequestParam(required = false) UUID organisationId) {
        var ids = managed.forRead(organisationId);
        var rows = ids == null ? places.findTop1000ByOrderByNameAsc() : ids.isEmpty() ? List.<PlaceEntity>of() : places.findTop1000ByOrganisationIdInOrderByNameAsc(ids);
        return dtos(rows);
    }
    @GetMapping("/{id}") public PlaceDto get(@PathVariable UUID id) { return dtos(List.of(readable(id))).get(0); }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) @Transactional
    public PlaceDto create(@Valid @RequestBody PlaceRequest request) {
        var place = new PlaceEntity(); place.setOrganisationId(managed.forWrite(request.organisationId())); apply(place, request);
        return dtos(List.of(places.save(place))).get(0);
    }
    @PutMapping("/{id}") @Transactional
    public PlaceDto update(@PathVariable UUID id, @Valid @RequestBody PlaceRequest request) {
        var place = writable(id);
        if (request.organisationId() != null && !request.organisationId().equals(place.getOrganisationId()))
            throw new BadRequestException("A place cannot move to another account; create it in that account instead");
        apply(place, request); return dtos(List.of(places.save(place))).get(0);
    }
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void delete(@PathVariable UUID id) { places.delete(writable(id)); }

    private void apply(PlaceEntity place, PlaceRequest request) {
        place.setName(request.name().trim()); place.setCategory(blank(request.category())); place.setIcon(blank(request.icon())); place.setColor(blank(request.color()));
        place.setLatitude(request.latitude()); place.setLongitude(request.longitude()); place.setRadiusM(request.radiusM() == null ? 50 : request.radiusM());
        place.setNotes(blank(request.notes())); place.setActive(request.active() == null || request.active());
    }
    private static String blank(String value) { return value == null || value.isBlank() ? null : value.trim(); }

    private List<PlaceDto> dtos(List<PlaceEntity> rows) {
        var names = new HashMap<UUID, String>();
        accounts.findAllById(rows.stream().map(PlaceEntity::getOrganisationId).filter(Objects::nonNull).distinct().toList())
                .forEach(account -> names.put(account.getId(), account.getName()));
        return rows.stream().map(p -> new PlaceDto(p.getId(), p.getOrganisationId(), names.get(p.getOrganisationId()), p.getName(), p.getCategory(), p.getIcon(), p.getColor(),
                p.getLatitude(), p.getLongitude(), p.getRadiusM(), p.getNotes(), p.isActive(), p.getCreatedAt(), p.getUpdatedAt())).toList();
    }

    public record PlaceDto(UUID id, UUID organisationId, String organisationName, String name, String category, String icon, String color,
                           double latitude, double longitude, double radiusM, String notes, boolean active, Instant createdAt, Instant updatedAt) {}
    public record PlaceRequest(@NotBlank @Size(max = 200) String name, @Size(max = 120) String category,
        @Pattern(regexp = "[a-zA-Z0-9_-]{1,40}") String icon, @Pattern(regexp = "#[a-fA-F0-9]{6}") String color,
        @NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
        @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude,
        @DecimalMin("0") @DecimalMax("50000") Double radiusM, @Size(max = 5000) String notes, Boolean active, UUID organisationId) {
        public PlaceRequest(String name, String category, String icon, String color, Double latitude, Double longitude, Double radiusM, String notes, Boolean active) {
            this(name, category, icon, color, latitude, longitude, radiusM, notes, active, null);
        }
    }
}
