package com.trackpro.controller;

import com.trackpro.exception.*;
import com.trackpro.model.LocationShareEntity;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import com.trackpro.service.DeviceDirectoryService;
import com.trackpro.licensing.DeviceLicenceGate;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
public class LocationShareController {
    private final LocationShareRepository shares; private final DeviceDirectoryService devices;
    private final DeviceRepository deviceRows; private final TelemetryEventRepository telemetry;
    private final AccountTree accounts; private final AuthAbuseGuard abuse; private final DeviceLicenceGate licences;
    public LocationShareController(LocationShareRepository shares, DeviceDirectoryService devices, DeviceRepository deviceRows,
            TelemetryEventRepository telemetry, AccountTree accounts, AuthAbuseGuard abuse, DeviceLicenceGate licences) {
        this.shares=shares; this.devices=devices; this.deviceRows=deviceRows; this.telemetry=telemetry; this.accounts=accounts; this.abuse=abuse; this.licences=licences;
    }
    public record Request(@NotNull UUID deviceId, @NotNull @Future Instant expiresAt) {}
    public record Share(UUID id, Instant expiresAt, Instant createdAt, Instant revokedAt, String token) {}
    public record Position(Double latitude, Double longitude, Instant recordedAt, Instant expiresAt) {}
    @PostMapping("/api/v1/location-shares") @ResponseStatus(HttpStatus.CREATED) @Transactional
    public Share create(@Valid @RequestBody Request request) {
        var device=devices.require(request.deviceId(),PlatformCapability.DEVICE_READ); licences.require(device.getId(),"control");
        if(device.getOrganisation()==null)throw new BadRequestException("The vehicle must belong to an account.");
        if(request.expiresAt().isAfter(Instant.now().plus(Duration.ofDays(30))))throw new BadRequestException("A live link can last at most 30 days.");
        byte[] bytes=new byte[32]; new SecureRandom().nextBytes(bytes); String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var share=new LocationShareEntity(); share.deviceId=device.getId(); share.organisationId=device.getOrganisation().getId(); share.createdBy=CurrentUser.userId(); share.expiresAt=request.expiresAt(); share.tokenHash=TokenHasher.sha256Hex(token);
        shares.saveAndFlush(share); return dto(share,token);
    }
    @GetMapping("/api/v1/location-shares/vehicle/{id}") @Transactional
    public List<Share> list(@PathVariable UUID id) {
        devices.require(id,PlatformCapability.DEVICE_READ);
        return shares.findByDeviceIdOrderByCreatedAtDesc(id).stream().filter(s->s.revokedAt==null&&s.expiresAt.isAfter(Instant.now())).map(s->dto(s,null)).toList();
    }
    @DeleteMapping("/api/v1/location-shares/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void revoke(@PathVariable UUID id) {
        var share=shares.findById(id).orElseThrow(()->new NotFoundException("Link not found"));
        var device=devices.require(share.deviceId,PlatformCapability.DEVICE_READ);
        if(device.getOrganisation()==null||!share.organisationId.equals(device.getOrganisation().getId()))throw new NotFoundException("Link not found");
        share.revokedAt=Instant.now(); shares.save(share);
    }
    @GetMapping("/api/v1/public/location-shares/{token}") @Transactional
    public ResponseEntity<Position> position(@PathVariable String token, HttpServletRequest request) {
        if(!token.matches("[A-Za-z0-9_-]{43}"))throw new NotFoundException("Link expired or unavailable");
        String hash=TokenHasher.sha256Hex(token); abuse.locationShare(hash,request.getRemoteAddr());
        var share=shares.findByTokenHash(hash).filter(s->s.revokedAt==null&&s.expiresAt.isAfter(Instant.now())).orElseThrow(()->new NotFoundException("Link expired or unavailable"));
        var device=deviceRows.findById(share.deviceId).orElseThrow(()->new NotFoundException("Link expired or unavailable"));
        if(device.getArchivedAt()!=null||device.getOrganisation()==null||!share.organisationId.equals(device.getOrganisation().getId())||!accounts.active(share.organisationId)||!licences.permits(device.getId(),"control"))throw new NotFoundException("Link expired or unavailable");
        var fix=telemetry.findLatestValidPosition(device.getId()).orElse(null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Referrer-Policy","no-referrer").body(new Position(fix==null?null:fix.getLatitude(),fix==null?null:fix.getLongitude(),fix==null?null:fix.getEventTime(),share.expiresAt));
    }
    private Share dto(LocationShareEntity share,String token) { return new Share(share.id,share.expiresAt,share.createdAt,share.revokedAt,token); }
}
