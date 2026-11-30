package com.trackpro.service;

import com.trackpro.dto.device.DeviceCreateRequest;
import com.trackpro.dto.device.DeviceDto;
import com.trackpro.dto.device.DeviceUpdateRequest;
import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import jakarta.transaction.Transactional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
public class DeviceService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.repository.TelemetryEventRepository telemetryRepository;
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.repository.OrganisationRepository organisations;
    private final DeviceRepository deviceRepository;
    private final UserRepository userRepository;
    private final DefaultTenant defaultTenant;
    private final DeviceDirectoryService directory;
    private final com.trackpro.licensing.LicenceGateway licences;
    private final FleetCapacity capacity;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.beans.factory.ObjectProvider<com.trackpro.gateway.TrackingGatewayService> trackingGateway;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private DeviceAccountLinkService accountLinks;
    /** Protocols with their own native listener (GT06 5023, Teltonika 5027): these never auto-enrol in the gateway. */
    private static final java.util.Set<String> NATIVE_INTAKE=java.util.Set.of("gt06","teltonika");

    public DeviceService(DeviceRepository deviceRepository, UserRepository userRepository,DefaultTenant defaultTenant,DeviceDirectoryService directory,com.trackpro.licensing.LicenceGateway licences,FleetCapacity capacity) {
        this.deviceRepository = deviceRepository;
        this.userRepository = userRepository;
        this.defaultTenant=defaultTenant;
        this.directory=directory;this.licences=licences;this.capacity=capacity;
    }

    public Page<DeviceDto> listMine(Pageable pageable) {return directory.page(pageable,"",null);}
    public Page<DeviceDto> searchMine(Pageable pageable,String search,java.util.List<UUID> organisations) {return directory.page(pageable,search,organisations);}
    @Transactional
    public DeviceDto createMine(DeviceCreateRequest req) {
        if (req.licencePackId() == null) throw new BadRequestException("Select an available licence before registering this device");
        if (deviceRepository.existsByImei(req.imei())) {
            throw new BadRequestException("IMEI already registered");
        }
        var userId = CurrentUser.userId();
        var owner = userRepository.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
        UUID accountId=req.organisationId()!=null?req.organisationId():owner.getOrganisation()==null?DefaultTenant.ID:owner.getOrganisation().getId();
        directory.requireAccount(accountId,com.trackpro.security.PlatformCapability.DEVICE_MANAGE);

        DeviceEntity device = new DeviceEntity();
        if(owner.getOrganisation()!=null&&accountId.equals(owner.getOrganisation().getId()))device.setOwner(owner);
        device.setOrganisation(req.organisationId()==null?defaultTenant.forOwner(owner):organisations.findById(accountId).orElseThrow(()->new NotFoundException("Account not found")));
        device.setImei(req.imei());
        device.setName(req.name());
        device.setProtocol(req.protocol());
        device.setRegistrationDetails(req.registrationDetails());
        if(req.mobileCarrier()!=null)device.setMobileCarrier(blankToNull(req.mobileCarrier()));
        if(req.simIccid()!=null)device.setSimIccid(req.simIccid());
        if(req.simApn()!=null)device.setSimApn(req.simApn());
        if(req.objectIcon()!=null){if(!OBJECT_ICONS.contains(req.objectIcon()))throw new BadRequestException("Unknown map icon");device.setObjectIcon(req.objectIcon());}
        if(req.odometerKm()!=null){device.setOdometerOffsetM(req.odometerKm().multiply(java.math.BigDecimal.valueOf(1000)).longValueExact());device.setOdometerCalibrationPending(true);}
        if (req.model() != null && !req.model().isBlank()) device.setModel(req.model().trim());
        if (req.simCard() != null) device.setSimNumber(req.simCard().trim());
        if (req.deviceType() != null && !req.deviceType().isBlank()) device.setDeviceType(req.deviceType().trim());
        if (req.firmware() != null && !req.firmware().isBlank()) device.setFirmware(req.firmware().trim());
        if (req.serialNo() != null) device.setSerialNo(req.serialNo().trim());
        if (req.vehiclePlate() != null) device.setVehiclePlate(req.vehiclePlate().trim());
        if (req.notes() != null) device.setNotes(req.notes().trim());
        if ("dashcam".equalsIgnoreCase(device.getDeviceType())) {
            device.setManufacturer("MC202P".equalsIgnoreCase(device.getModel())?"METTAX":"JT808");
            if (device.getModel() == null) device.setModel("JT808 recorder");
        }
        capacity.check(null,device.getOrganisation().getId(),device.getDeviceType(),null,1);
        device=deviceRepository.save(device);
        if(req.licencePackId()!=null){
            deviceRepository.flush();licences.assign(req.licencePackId(),device.getId(),false);
            // GT06 and Teltonika trackers report on their native listeners (5023, 5027); switching them to the
            // tracking gateway is opt-in from Fuel Hub. Models served only by the gateway (Queclink and others) enrol now.
            String protocol=device.getProtocol()==null?"":device.getProtocol().toLowerCase(java.util.Locale.ROOT);
            if(trackingGateway!=null&&!NATIVE_INTAKE.contains(protocol)&&!"dashcam".equalsIgnoreCase(device.getDeviceType())){
                var gateway=trackingGateway.getIfAvailable();
                if(gateway!=null&&gateway.supportsNewDevice(protocol))gateway.connect(device.getId(),new com.trackpro.gateway.TrackingGatewayService.Connection(true,protocol));
            }
        }
        if(req.secondaryAccountId()!=null&&accountLinks!=null)accountLinks.linkOnRegistration(device,req.secondaryAccountId());
        return toDto(device);
    }

    public DeviceDto getMine(UUID id) {
        return toDto(directory.require(id,com.trackpro.security.PlatformCapability.DEVICE_READ));
    }

    static final java.util.Set<String> OBJECT_ICONS = java.util.Set.of("car","pickup","van","bus","truck","trailer","container",
            "tractor","equipment","ambulance","motorcycle","keke");

    private static String blankToNull(String value) { String trimmed = value.trim(); return trimmed.isEmpty() ? null : trimmed; }

    @Transactional
    public DeviceDto updateMine(UUID id, DeviceUpdateRequest req) {
        var device = directory.require(id,com.trackpro.security.PlatformCapability.DEVICE_MANAGE);
        device.setName(req.name().trim());
        if(req.registrationDetails()!=null)device.setRegistrationDetails(req.registrationDetails());
        if(req.protocol()!=null)device.setProtocol(req.protocol());
        if (req.odometerKm() != null) {
            long desired = req.odometerKm().multiply(java.math.BigDecimal.valueOf(1000)).longValueExact();
            Long hardware = device.hasHardwareOdometer()
                    ? telemetryRepository.findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(id).map(com.trackpro.model.TelemetryEvent::getOdometerM).orElse(null)
                    : null;
            if (hardware != null) {
                device.setOdometerOffsetM(desired - hardware);
                device.setOdometerCalibrationPending(false);
            } else if (device.hasHardwareOdometer()) {
                // Applied against the tracker's next odometer reading.
                device.setOdometerOffsetM(desired);
                device.setOdometerCalibrationPending(true);
            } else {
                // GPS-derived odometer: the dashboard reading becomes the base for accumulated GPS distance.
                device.setOdometerOffsetM(desired - (device.getGpsOdometerM() == null ? 0L : device.getGpsOdometerM()));
                device.setOdometerCalibrationPending(false);
            }
        }
        if (req.vehiclePlate() != null) device.setVehiclePlate(blankToNull(req.vehiclePlate()));
        if (req.simNumber() != null) device.setSimNumber(blankToNull(req.simNumber()));
        if (req.mobileCarrier() != null) device.setMobileCarrier(blankToNull(req.mobileCarrier()));
        if (req.notes() != null) device.setNotes(blankToNull(req.notes()));
        if (req.objectIcon() != null && !req.objectIcon().isBlank()) {
            String icon = req.objectIcon().trim().toLowerCase(java.util.Locale.ROOT);
            if (!OBJECT_ICONS.contains(icon)) throw new BadRequestException("Unknown map icon");
            device.setObjectIcon(icon);
        }
        return toDto(deviceRepository.save(device));
    }

    /** Archives (never deletes) so telemetry, alerts, fuel and trip history survive; see DeviceArchival. */
    @Transactional
    public void deleteMine(UUID id) {
        var device = directory.require(id,com.trackpro.security.PlatformCapability.DEVICE_MANAGE);
        DeviceArchival.archive(deviceRepository,licences,device);
    }

    public static DeviceDto toDto(DeviceEntity e) {
        var org = e.getOrganisation();
        var owner = e.getOwner();
        return new DeviceDto(
                e.getId(), e.getImei(), e.getName(),
                e.getDeviceType(), e.getFirmware(), e.getVehiclePlate(),
                e.getStatus(), e.getCreatedAt(),
                org != null ? org.getId() : null,
                org != null ? org.getName() : null,
                owner != null ? owner.getDisplayName() : null,
                e.getObjectIcon() == null || e.getObjectIcon().isBlank() ? "car" : e.getObjectIcon(),
                e.getBleMacAddress(),
                e.getGatewayDevice() != null ? e.getGatewayDevice().getId() : null,
                e.getGatewayDevice() != null ? e.getGatewayDevice().getName() : null,
                e.getFuelMeasurementRange(),
                e.getTankCapacityLiters(),
                e.getSensorBatteryLowMv(),
                e.getSimNumber() != null && !e.getSimNumber().isBlank() ? e.getSimNumber() : e.getSimCard(),
                e.getMobileCarrier(),
                e.getNotes(),e.getProtocol(),e.getRegistrationDetails(),e.getModel()
        );
    }
}
