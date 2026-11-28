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
    private final com.trackpro.geocode.ReverseGeocodeService geocoder;
    public LocationShareController(LocationShareRepository shares, DeviceDirectoryService devices, DeviceRepository deviceRows,
            TelemetryEventRepository telemetry, AccountTree accounts, AuthAbuseGuard abuse, DeviceLicenceGate licences,
            com.trackpro.geocode.ReverseGeocodeService geocoder) {
        this.geocoder=geocoder;
        this.shares=shares; this.devices=devices; this.deviceRows=deviceRows; this.telemetry=telemetry; this.accounts=accounts; this.abuse=abuse; this.licences=licences;
    }
    public record Request(@NotNull UUID deviceId, @NotNull @Future Instant expiresAt, Instant startsAt, String shareType, @Size(max=80) String label,
            Boolean showName, Boolean showPlate, Boolean showSpeed, Boolean showAddress) {
        public Request(UUID deviceId, Instant expiresAt){this(deviceId,expiresAt,null,null,null,null,null,null,null);}
    }
    public record Share(UUID id, Instant expiresAt, Instant createdAt, Instant revokedAt, String token, String shareType, Instant startsAt, String label,
            boolean showName, boolean showPlate, boolean showSpeed, boolean showAddress) {}
    /** state: ACTIVE, or SCHEDULED before startsAt (no position). Withheld details are null. */
    public record Position(Double latitude, Double longitude, Instant recordedAt, Instant expiresAt, String state, String shareType, Instant startsAt,
            String vehicleName, String plate, Double speedKph, Double headingDeg, Boolean moving, Boolean ignition, String address, String label) {}
    @PostMapping("/api/v1/location-shares") @ResponseStatus(HttpStatus.CREATED) @Transactional
    public Share create(@Valid @RequestBody Request request) {
        var device=devices.require(request.deviceId(),PlatformCapability.DEVICE_READ); licences.require(device.getId(),"control");
        if(device.getOrganisation()==null)throw new BadRequestException("The vehicle must belong to an account.");
        if(request.expiresAt().isAfter(Instant.now().plus(Duration.ofDays(30))))throw new BadRequestException("A live link can last at most 30 days.");
        byte[] bytes=new byte[32]; new SecureRandom().nextBytes(bytes); String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var share=new LocationShareEntity(); share.deviceId=device.getId(); share.organisationId=device.getOrganisation().getId(); share.createdBy=CurrentUser.userId(); share.expiresAt=request.expiresAt(); share.tokenHash=TokenHasher.sha256Hex(token);
        String type=request.shareType()==null?"LIVE":request.shareType().toUpperCase(Locale.ROOT);
        if(!type.equals("LIVE")&&!type.equals("SNAPSHOT"))throw new BadRequestException("Choose a live or snapshot link.");
        if(request.startsAt()!=null){
            if(!request.startsAt().isBefore(request.expiresAt()))throw new BadRequestException("The link must start before it expires.");
            if(type.equals("SNAPSHOT"))throw new BadRequestException("A snapshot link shares the current position and cannot start later.");
            share.startsAt=request.startsAt();
        }
        share.shareType=type; share.label=request.label()==null||request.label().isBlank()?null:request.label().strip();
        share.showName=Boolean.TRUE.equals(request.showName()); share.showPlate=Boolean.TRUE.equals(request.showPlate());
        share.showSpeed=Boolean.TRUE.equals(request.showSpeed()); share.showAddress=Boolean.TRUE.equals(request.showAddress());
        if(type.equals("SNAPSHOT")){
            var fix=telemetry.findLatestValidPosition(device.getId()).orElseThrow(()->new BadRequestException("This vehicle has no position to share yet."));
            share.snapLatitude=fix.getLatitude(); share.snapLongitude=fix.getLongitude(); share.snapRecordedAt=fix.getEventTime();
        }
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
        var now=Instant.now();
        String name=share.showName?device.getName():null, plate=share.showPlate?device.getVehiclePlate():null;
        var ok=ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Referrer-Policy","no-referrer");
        if(share.startsAt!=null&&now.isBefore(share.startsAt))
            return ok.body(new Position(null,null,null,share.expiresAt,"SCHEDULED",share.shareType,share.startsAt,name,plate,null,null,null,null,null,share.label));
        Double lat,lon,speed=null,heading=null;Instant at;Boolean ignition=null,moving=null;
        if("SNAPSHOT".equals(share.shareType)){lat=share.snapLatitude;lon=share.snapLongitude;at=share.snapRecordedAt;}
        else{
            var fix=telemetry.findLatestValidPosition(device.getId()).orElse(null);
            lat=fix==null?null:fix.getLatitude();lon=fix==null?null:fix.getLongitude();at=fix==null?null:fix.getEventTime();
            if(fix!=null){speed=fix.getSpeedKph();heading=fix.getHeadingDeg();ignition=fix.getIgnition();
                moving=speed!=null&&speed>3&&at!=null&&at.isAfter(now.minus(Duration.ofMinutes(10)));}
        }
        String address=null;
        if(share.showAddress&&lat!=null&&lon!=null){try{address=geocoder.reverse(lat,lon).map(com.trackpro.geocode.ReverseGeocodeService.Result::label).orElse(null);}catch(RuntimeException unavailable){address=null;}}
        return ok.body(new Position(lat,lon,at,share.expiresAt,"ACTIVE",share.shareType,share.startsAt,name,plate,share.showSpeed?speed:null,share.showSpeed?heading:null,share.showSpeed?moving:null,share.showSpeed?ignition:null,address,share.label));
    }
    private Share dto(LocationShareEntity share,String token) { return new Share(share.id,share.expiresAt,share.createdAt,share.revokedAt,token,share.shareType,share.startsAt,share.label,share.showName,share.showPlate,share.showSpeed,share.showAddress); }
}
