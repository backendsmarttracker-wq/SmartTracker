package com.trackpro.service;

import com.trackpro.dto.location.LocationDto;
import com.trackpro.dto.location.LocationIngestRequest;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.LocationEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.LocationRepository;
import com.trackpro.security.CurrentUser;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

@Service
public class LocationService {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.trackpro.service.DeviceAccountLinks accountLinks;
    private final DeviceRepository deviceRepository;
    private final LocationRepository locationRepository;
    private final SimpMessagingTemplate messagingTemplate;
    private final DeviceDirectoryService directory;
    private final FleetReadScope fleet;
    private final com.trackpro.licensing.DeviceLicenceGate licences;

    public LocationService(
            DeviceRepository deviceRepository,
            LocationRepository locationRepository,
            SimpMessagingTemplate messagingTemplate,DeviceDirectoryService directory,FleetReadScope fleet,com.trackpro.licensing.DeviceLicenceGate licences
    ) {
        this.deviceRepository = deviceRepository;
        this.locationRepository = locationRepository;
        this.messagingTemplate = messagingTemplate;
        this.directory=directory;this.fleet=fleet;this.licences=licences;
    }

    @Transactional
    public LocationDto ingestForMyDevice(UUID deviceId, LocationIngestRequest req) {
        var device = directory.require(deviceId,com.trackpro.security.PlatformCapability.DEVICE_MANAGE);
        licences.require(deviceId,"control");
        if(req.recordedAt()==null||req.recordedAt().isAfter(Instant.now().plusSeconds(300))||!Double.isFinite(req.latitude())||!Double.isFinite(req.longitude())||Math.abs(req.latitude())>90||Math.abs(req.longitude())>180
            ||!validMeasurement(req.speedKph())||!validMeasurement(req.accuracyM())||!validMeasurement(req.headingDeg())||req.headingDeg()!=null&&req.headingDeg()>360)
            throw new com.trackpro.exception.BadRequestException("Invalid location or capture time");

        LocationEntity loc = new LocationEntity();
        loc.setDevice(device);
        loc.setLatitude(req.latitude());
        loc.setLongitude(req.longitude());
        loc.setSpeedKph(req.speedKph());
        loc.setHeadingDeg(req.headingDeg());
        loc.setAccuracyM(req.accuracyM());
        loc.setRecordedAt(req.recordedAt());
        LocationEntity saved = locationRepository.save(loc);

        LocationDto dto = toDto(saved);
        if(device.getDataVisibleFrom()==null||!req.recordedAt().isBefore(device.getDataVisibleFrom())){
            CommittedEffects.run(()->messagingTemplate.convertAndSend("/topic/locations", dto));
            CommittedEffects.run(()->messagingTemplate.convertAndSend("/topic/devices/" + deviceId + "/location", dto));
            UUID account=device.getOrganisation()==null?null:device.getOrganisation().getId();
            if(account!=null)CommittedEffects.run(()->messagingTemplate.convertAndSend("/topic/accounts/" + account + "/locations", dto));
            if(accountLinks!=null)for(UUID linked:accountLinks.accounts(deviceId))if(!linked.equals(account))CommittedEffects.run(()->messagingTemplate.convertAndSend("/topic/accounts/" + linked + "/locations", dto));
        }
        return dto;
    }

    @Transactional
    public LocationDto latestForMyDevice(UUID deviceId) {
        directory.require(deviceId,com.trackpro.security.PlatformCapability.DEVICE_READ);licences.require(deviceId,"control");
        var latest = locationRepository.findTopByDeviceIdOrderByRecordedAtDesc(deviceId)
                .orElseThrow(() -> new NotFoundException("No locations"));
        return toDto(latest);
    }

    @Transactional
    public List<LocationDto> latestForMyDevices() {
        var devices = fleet.devices(null,"control","all");
        var ids = devices.stream().map(d -> d.getId()).toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        var rows=new java.util.ArrayList<LocationDto>();
        for(int offset=0;offset<ids.size();offset+=200)rows.addAll(locationRepository.findLatestForDevices(ids.subList(offset,Math.min(offset+200,ids.size()))).stream().map(LocationService::toDto).toList());
        return List.copyOf(rows);
    }

    @Transactional
    public List<LocationDto> historyForMyDevice(UUID deviceId, Instant from, Instant to) {
        directory.require(deviceId,com.trackpro.security.PlatformCapability.DEVICE_READ);licences.require(deviceId,"history");
        if(from==null||to==null||!from.isBefore(to)||java.time.Duration.between(from,to).compareTo(java.time.Duration.ofDays(31))>0)
            throw new com.trackpro.exception.BadRequestException("Choose a period of at most 31 days");
        return FleetReadScope.bounded(locationRepository.findHistory(deviceId, from, to,org.springframework.data.domain.PageRequest.of(0,10001)),10000).stream().map(LocationService::toDto).toList();
    }

    static LocationDto toDto(LocationEntity e) {
        return new LocationDto(
                e.getId(),
                e.getDevice().getId(),
                e.getLatitude(),
                e.getLongitude(),
                e.getSpeedKph(),
                e.getHeadingDeg(),
                e.getAccuracyM(),
                e.getRecordedAt(),
                e.getReceivedAt()
        );
    }
    private static boolean validMeasurement(Double value){return value==null||Double.isFinite(value)&&value>=0;}
}
