package com.trackpro.controller;

import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.PlaceEntity;
import com.trackpro.repository.PlaceRepository;
import com.trackpro.security.TenantAccess;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/places")
public class PlaceController {
    private final PlaceRepository places;
    private final TenantAccess access;
    public PlaceController(PlaceRepository places, TenantAccess access) { this.places = places; this.access = access; }
    private UUID organisation() {
        var id = access.resolve().organisationId();
        if (id == null) throw new BadRequestException("Select an organisation to manage places.");
        return id;
    }
    private PlaceEntity mine(UUID id) { return places.findByIdAndOrganisationId(id, organisation()).orElseThrow(() -> new NotFoundException("Place not found")); }
    /** Root without an own account reads every account's places (the live map overlays them); managing still needs an account. */
    @GetMapping public List<PlaceEntity> list() {
        var context = access.resolve();
        if (context.organisationId() == null && context.root()) return places.findTop1000ByOrderByNameAsc();
        return places.findByOrganisationIdOrderByNameAsc(organisation());
    }
    @GetMapping("/{id}") public PlaceEntity get(@PathVariable UUID id) { return mine(id); }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) @Transactional
    public PlaceEntity create(@Valid @RequestBody PlaceRequest request) {
        var place = new PlaceEntity(); place.setOrganisationId(organisation()); apply(place, request); return places.save(place);
    }
    @PutMapping("/{id}") @Transactional
    public PlaceEntity update(@PathVariable UUID id, @Valid @RequestBody PlaceRequest request) {
        var place = mine(id); apply(place, request); return places.save(place);
    }
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void delete(@PathVariable UUID id) { places.delete(mine(id)); }
    private void apply(PlaceEntity place, PlaceRequest request) {
        place.setName(request.name().trim()); place.setCategory(request.category()); place.setIcon(request.icon()); place.setColor(request.color());
        place.setLatitude(request.latitude()); place.setLongitude(request.longitude()); place.setRadiusM(request.radiusM() == null ? 50 : request.radiusM());
        place.setNotes(request.notes()); place.setActive(request.active() == null || request.active());
    }
    public record PlaceRequest(@NotBlank @Size(max = 200) String name, @Size(max = 120) String category,
        @Pattern(regexp = "[a-zA-Z0-9_-]{1,40}") String icon, @Pattern(regexp = "#[a-fA-F0-9]{6}") String color,
        @NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
        @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude,
        @DecimalMin("0") @DecimalMax("50000") Double radiusM, @Size(max = 5000) String notes, Boolean active) {}
}
