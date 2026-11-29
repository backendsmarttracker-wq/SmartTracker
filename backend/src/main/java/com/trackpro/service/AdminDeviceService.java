package com.trackpro.service;

import com.trackpro.dto.admin.AdminBulkDeviceRequest;
import com.trackpro.dto.admin.AdminDeviceDto;
import com.trackpro.dto.admin.AdminDeviceUpdateRequest;
import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.DeviceCommandPasswordCipher;
import com.trackpro.sms.DeviceActivationService;
import jakarta.transaction.Transactional;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
public class AdminDeviceService {

    private final DeviceRepository deviceRepository;
    private final OrganisationRepository orgRepository;
    private final UserRepository userRepository;
    private final DeviceActivationService activationService;
    private final DeviceCommandPasswordCipher commandPasswordCipher;
    private final com.trackpro.licensing.LicenceGateway licences;
    private final FleetCapacity capacity;
    private final DeviceDataTransfer dataTransfer;

    public AdminDeviceService(DeviceRepository deviceRepository,
                              OrganisationRepository orgRepository,
                              UserRepository userRepository,
                              DeviceActivationService activationService,
                              DeviceCommandPasswordCipher commandPasswordCipher,
                              com.trackpro.licensing.LicenceGateway licences,FleetCapacity capacity,DeviceDataTransfer dataTransfer) {
        this.deviceRepository = deviceRepository;
        this.orgRepository = orgRepository;
        this.userRepository = userRepository;
        this.activationService = activationService;
        this.commandPasswordCipher = commandPasswordCipher;
        this.licences=licences;this.capacity=capacity;this.dataTransfer=dataTransfer;
    }

    @Transactional
    public Page<AdminDeviceDto> list(Pageable pageable) {
        return deviceRepository.findAll(pageable).map(AdminDeviceService::toDto);
    }

    /** Paged admin register with optional search (name, IMEI, plate, account name), status and plated-only filters. */
    @Transactional
    public Page<AdminDeviceDto> search(String search, List<String> statuses, boolean plated, UUID accountId, Pageable pageable) {
        String term = search == null ? "" : search.trim().toLowerCase(java.util.Locale.ROOT);
        if (term.length() > 200) term = term.substring(0, 200);
        List<String> wanted = statuses == null ? List.of() : statuses.stream().filter(value -> value != null && !value.isBlank()).toList();
        return deviceRepository.adminSearch(term, wanted.isEmpty(), wanted.isEmpty() ? List.of("") : wanted, plated,
                accountId == null, accountId == null ? new UUID(0, 0) : accountId, pageable)
                .map(AdminDeviceService::toDto);
    }

    @Transactional
    public AdminDeviceDto get(UUID id) {
        return toDto(deviceRepository.findById(id).orElseThrow(() -> new NotFoundException("Device not found")));
    }

    @Transactional
    public void checkActivation(String imei) {
        DeviceEntity d = deviceRepository.findByImei(imei)
                .orElseThrow(() -> new NotFoundException("Device not found: " + imei));
        d.setActivationStatus("PENDING");d.setActivationAttemptedAt(java.time.Instant.now());deviceRepository.save(d);
        CommittedEffects.run(()->activationService.initiateCheck(d));
    }

    @Transactional
    public List<AdminDeviceDto> bulkAdd(AdminBulkDeviceRequest req) {
        var user = req.userId() != null
                ? userRepository.findById(req.userId()).orElseThrow(() -> new NotFoundException("User not found"))
                : null;
        var org = req.organisationId() != null
                ? orgRepository.findById(req.organisationId()).orElseThrow(() -> new NotFoundException("Organisation not found"))
                : user!=null&&user.getOrganisation()!=null?user.getOrganisation()
                : orgRepository.findById(DefaultTenant.ID).orElseThrow(()->new IllegalStateException("Default fleet account has not been provisioned"));
        if(user!=null&&user.getOrganisation()!=null&&!org.getId().equals(user.getOrganisation().getId()))
            throw new BadRequestException("Owner must belong to the selected account");

        String deviceKind=req.deviceType()==null?"":req.deviceType().trim();
        boolean inheritedLicence=req.gatewayDeviceId()!=null && ("fuel sensor".equalsIgnoreCase(deviceKind)||"dashcam".equalsIgnoreCase(deviceKind));
        if(!inheritedLicence && req.licencePackId()==null)throw new BadRequestException("Select an available licence before registering this device");
        if(req.imeis()==null||req.imeis().isEmpty()||req.imeis().size()>1000)throw new BadRequestException("Register 1–1000 devices at a time");
        if(req.gatewayDeviceId()!=null&&("fuel sensor".equalsIgnoreCase(deviceKind)||"dashcam".equalsIgnoreCase(deviceKind))){
            var gateway=deviceRepository.findById(req.gatewayDeviceId()).orElseThrow(()->new NotFoundException("Assigned vehicle not found"));
            if(gateway.getOrganisation()==null)throw new BadRequestException("Assign the vehicle to an account before linking accessories");
            if(req.organisationId()!=null&&!org.getId().equals(gateway.getOrganisation().getId()))throw new BadRequestException("Accessory and assigned vehicle must belong to the same account");
            org=gateway.getOrganisation();
        }
        if(user!=null)validateOwner(user,org.getId());
        capacity.check(null,org.getId(),deviceKind,req.gatewayDeviceId(),req.imeis().size());

        List<AdminDeviceDto> result = new ArrayList<>();
        for (String rawImei : req.imeis()) {
            String imei = rawImei.trim();
            boolean fuelSensor = "fuel sensor".equalsIgnoreCase(deviceKind);
            if ((!fuelSensor && !imei.matches("^[0-9]{10,20}$"))
                    || (fuelSensor && !imei.matches("^[A-Za-z0-9_-]{6,32}$"))) {
                throw new BadRequestException(fuelSensor ? "Invalid fuel sensor serial number: " + imei : "Invalid IMEI: " + imei);
            }
            if (deviceRepository.existsByImei(imei)) {
                throw new BadRequestException("IMEI already registered: " + imei);
            }
            DeviceEntity d = new DeviceEntity();
            d.setImei(imei);
            d.setName(req.name() == null || req.name().isBlank() ? imei : req.name().trim());
            if (req.deviceType() != null) d.setDeviceType(req.deviceType().trim());
            if (req.firmware() != null) d.setFirmware(req.firmware());
            if (req.simCard() != null) d.setSimCard(req.simCard());
            if (req.serialNo() != null) d.setSerialNo(req.serialNo());
            if (req.vehiclePlate() != null) d.setVehiclePlate(req.vehiclePlate());
            if (req.notes() != null) d.setNotes(req.notes());
            if (req.simNumber() != null) d.setSimNumber(req.simNumber());
            if (req.simApn() != null) d.setSimApn(req.simApn());
            if (req.manufacturer() != null) d.setManufacturer(req.manufacturer());
            if (req.model() != null) d.setModel(req.model());
            applyDashcamDefaults(d);
            if (req.simIccid() != null) d.setSimIccid(req.simIccid());
            if (req.mobileCarrier() != null) d.setMobileCarrier(req.mobileCarrier());
            if (req.objectIcon() != null) d.setObjectIcon(normaliseObjectIcon(req.objectIcon()));
            d.setOrganisation(org);
            applyAccessoryAssignment(d, req.gatewayDeviceId());
            applyFuelSensorConfiguration(d, req.bleMacAddress(), req.gatewayDeviceId(),
                    req.fuelMeasurementRange(), req.tankCapacityLiters(), req.fuelCalibrationJson(), req.sensorBatteryLowMv());
            updateCommandPassword(d, req.smsCommandPassword());
            if(d.getGatewayDevice()!=null&&!d.getOrganisation().getId().equals(d.getGatewayDevice().getOrganisation().getId())){
                if(req.organisationId()!=null)throw new BadRequestException("Accessory and assigned vehicle must belong to the same account");
                d.setOrganisation(d.getGatewayDevice().getOrganisation());
            }
            if(user!=null&&user.getOrganisation()!=null&&!d.getOrganisation().getId().equals(user.getOrganisation().getId()))throw new BadRequestException("Owner must belong to the device account");
            d.setOwner(user);
            if (user != null) d.getAssignedUsers().add(user);
            boolean assigned = org != null || user != null;
            d.setStatus(assigned ? "Assigned" : "Unassigned");
            DeviceEntity saved = deviceRepository.save(d);
            if(!inheritedLicence){deviceRepository.flush();licences.assign(req.licencePackId(),saved.getId(),false);}
            result.add(toDto(saved));
            initiateActivationIfTracker(saved);
        }
        return result;
    }

    @Transactional
    public AdminDeviceDto update(UUID deviceId, AdminDeviceUpdateRequest req) {
        DeviceEntity d = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new NotFoundException("Device not found"));
        if(measurementBoundary!=null)measurementBoundary.lock(d);

        if (req.deviceType() != null
                && ("fuel sensor".equalsIgnoreCase(req.deviceType().trim())
                    || "dashcam".equalsIgnoreCase(req.deviceType().trim()))
                && !deviceRepository.findByGatewayDeviceId(deviceId,
                    org.springframework.data.domain.PageRequest.of(0, 1)).isEmpty()) {
            throw new BadRequestException("Detach the vehicle's accessories before changing it to an accessory");
        }
        if (req.name() != null) d.setName(req.name().trim());
        if (req.deviceType() != null) d.setDeviceType(req.deviceType().trim());
        if (req.firmware() != null) d.setFirmware(req.firmware().trim());
        if (req.simCard() != null) d.setSimCard(req.simCard().trim());
        if (req.serialNo() != null) d.setSerialNo(req.serialNo().trim());
        if (req.vehiclePlate() != null) d.setVehiclePlate(req.vehiclePlate().trim());
        if (req.notes() != null) d.setNotes(req.notes().trim());
        if (req.simNumber() != null) d.setSimNumber(req.simNumber().trim());
        if (req.simApn() != null) d.setSimApn(req.simApn().trim());
        if (req.manufacturer() != null) d.setManufacturer(req.manufacturer().trim());
        if (req.model() != null) d.setModel(req.model().trim());
        applyDashcamDefaults(d);
        if (req.simIccid() != null) d.setSimIccid(req.simIccid().trim());
        if (req.mobileCarrier() != null) d.setMobileCarrier(req.mobileCarrier().trim());
        if (req.objectIcon() != null) d.setObjectIcon(normaliseObjectIcon(req.objectIcon()));
        applyAccessoryAssignment(d, req.gatewayDeviceId());
        applyFuelSensorConfiguration(d, req.bleMacAddress(), req.gatewayDeviceId(),
                req.fuelMeasurementRange(), req.tankCapacityLiters(), req.fuelCalibrationJson(), req.sensorBatteryLowMv());
        updateCommandPassword(d, req.smsCommandPassword());

        capacity.check(d.getId(),d.getOrganisation().getId(),d.getDeviceType(),d.getGatewayDevice()==null?null:d.getGatewayDevice().getId(),1);
        return toDto(deviceRepository.save(d));
    }

    @Transactional
    public AdminDeviceDto assignOrganisation(UUID deviceId, UUID orgId) {
        DeviceEntity d = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new NotFoundException("Device not found"));
        var org = orgRepository.findById(orgId)
                .orElseThrow(() -> new NotFoundException("Organisation not found"));
        if(!com.trackpro.security.AccountStatus.operational(org.getStatus()))throw new BadRequestException("Destination account must be active");
        if(d.getGatewayDevice()!=null&&!orgId.equals(d.getGatewayDevice().getOrganisation().getId()))throw new BadRequestException("Move the assigned vehicle and its accessories together");
        capacity.check(d.getId(),orgId,d.getDeviceType(),d.getGatewayDevice()==null?null:d.getGatewayDevice().getId(),1);
        if(d.getOrganisation()==null||!orgId.equals(d.getOrganisation().getId())){
            licences.release(deviceId);
            dataTransfer.prepare(d,org);
            d.setOwner(null);d.getAssignedUsers().clear();
            moveAccessories(d,org);
        }
        d.setOrganisation(org);
        d.setStatus("Assigned");
        DeviceEntity saved = deviceRepository.save(d);
        AdminDeviceDto dto = toDto(saved);
        initiateActivationIfTracker(saved);
        return dto;
    }

    @Transactional
    public AdminDeviceDto assignUser(UUID deviceId, UUID userId) {
        DeviceEntity d = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new NotFoundException("Device not found"));
        var user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        validateOwner(user,d.getOrganisation()==null?null:d.getOrganisation().getId());
        d.setOwner(user);
        d.getAssignedUsers().add(user);
        d.setStatus("Assigned");
        DeviceEntity saved = deviceRepository.save(d);
        AdminDeviceDto dto = toDto(saved);
        initiateActivationIfTracker(saved);
        return dto;
    }

    @Transactional
    public AdminDeviceDto assignUsers(UUID deviceId, List<UUID> userIds) {
        DeviceEntity d = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new NotFoundException("Device not found"));
        List<UUID> uniqueIds = userIds == null ? List.of() : userIds.stream().distinct().toList();
        var users = userRepository.findAllById(uniqueIds);
        if (users.size() != uniqueIds.size()) {
            throw new BadRequestException("One or more selected users do not exist");
        }
        for(var user:users)validateOwner(user,d.getOrganisation()==null?null:d.getOrganisation().getId());

        d.setAssignedUsers(new LinkedHashSet<>(users));
        if (d.getOwner() == null || uniqueIds.stream().noneMatch(id -> id.equals(d.getOwner().getId()))) {
            d.setOwner(users.isEmpty() ? null : users.get(0));
        }
        d.setStatus(d.getOrganisation() != null || !users.isEmpty() ? "Assigned" : "Unassigned");
        DeviceEntity saved = deviceRepository.save(d);
        initiateActivationIfTracker(saved);
        return toDto(saved);
    }

    @Transactional
    public AdminDeviceDto unassign(UUID deviceId) {
        DeviceEntity d = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new NotFoundException("Device not found"));
        if(d.getGatewayDevice()!=null)throw new BadRequestException("Detach the accessory from its vehicle before returning it to inventory");
        var platform=orgRepository.findById(DefaultTenant.ID).orElseThrow(()->new IllegalStateException("Default fleet account has not been provisioned"));
        capacity.check(d.getId(),platform.getId(),d.getDeviceType(),null,1);
        licences.release(deviceId);dataTransfer.prepare(d,platform);moveAccessories(d,platform);
        d.setOrganisation(platform);
        d.setOwner(null);
        d.getAssignedUsers().clear();
        d.setStatus("Unassigned");
        return toDto(deviceRepository.save(d));
    }
    private void moveAccessories(DeviceEntity gateway,com.trackpro.model.OrganisationEntity target){
        var accessories=deviceRepository.findByGatewayDeviceId(gateway.getId(),org.springframework.data.domain.PageRequest.of(0,1001));
        if(accessories.size()>1000)throw new BadRequestException("Too many linked accessories; review this vehicle before transfer");
        for(var accessory:accessories){licences.release(accessory.getId());dataTransfer.prepare(accessory,target);accessory.setOrganisation(target);accessory.setOwner(null);accessory.getAssignedUsers().clear();deviceRepository.save(accessory);}
    }
    private static void validateOwner(com.trackpro.model.UserEntity user,UUID account){
        boolean defaultRoot=DefaultTenant.ID.equals(account)&&com.trackpro.security.PlatformRoles.isSuperAdmin(user);
        if(!user.isEnabled()||!defaultRoot&&(user.getOrganisation()==null||!user.getOrganisation().getId().equals(account)))throw new BadRequestException("Choose an active user in the device account");
    }

    /** Archives (never deletes) so telemetry, alerts, fuel and trip history survive; see DeviceArchival. */
    @Transactional
    public void delete(UUID id) {
        DeviceEntity d = deviceRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Device not found"));
        DeviceArchival.archive(deviceRepository,licences,d);
    }

    private void updateCommandPassword(DeviceEntity device, String password) {
        if (password == null) return;
        device.setSmsCommandPasswordEncrypted(password.isBlank() ? null : commandPasswordCipher.encrypt(password));
    }

    private static String normaliseObjectIcon(String value) {
        if (value == null || value.isBlank()) return "car";
        String key = value.trim().toLowerCase();
        return switch (key) {
            case "car", "van", "truck", "bus", "pickup", "motorcycle", "trailer",
                    "container", "ambulance", "tractor", "equipment" -> key;
            default -> "car";
        };
    }

    private static void applyDashcamDefaults(DeviceEntity device) {
        if (!"dashcam".equalsIgnoreCase(device.getDeviceType())) return;
        if (device.getManufacturer() == null || device.getManufacturer().isBlank()) device.setManufacturer("METTAX");
        if (device.getModel() == null || device.getModel().isBlank()) device.setModel("MC202P");
        if (device.getSerialNo() == null || !device.getSerialNo().matches("[0-9]{6,20}")) {
            throw new BadRequestException("Dashcam Device ID must contain 6 to 20 digits");
        }
    }

    private void applyAccessoryAssignment(DeviceEntity device, UUID vehicleId) {
        boolean fuelSensor = "fuel sensor".equalsIgnoreCase(device.getDeviceType());
        boolean dashcam = "dashcam".equalsIgnoreCase(device.getDeviceType());
        if (!fuelSensor && !dashcam) {
            device.setGatewayDevice(null);
            return;
        }
        if (fuelSensor && vehicleId == null) {
            throw new BadRequestException("Fuel sensor must be assigned to a vehicle tracker");
        }
        if (vehicleId == null) {
            device.setGatewayDevice(null);
            return;
        }
        DeviceEntity vehicle = deviceRepository.findById(vehicleId)
                .orElseThrow(() -> new NotFoundException("Assigned vehicle tracker not found"));
        if (vehicle.getId().equals(device.getId())) {
            throw new BadRequestException("A device cannot be assigned to itself");
        }
        if ("fuel sensor".equalsIgnoreCase(vehicle.getDeviceType())
                || "dashcam".equalsIgnoreCase(vehicle.getDeviceType())) {
            throw new BadRequestException("Select a vehicle GPS tracker, not another accessory");
        }
        if(device.getId()!=null&&device.getOrganisation()!=null&&!device.getOrganisation().getId().equals(vehicle.getOrganisation().getId()))throw new BadRequestException("Move the accessory to the vehicle account before linking it");
        device.setGatewayDevice(vehicle);
    }

    private void applyFuelSensorConfiguration(DeviceEntity device, String macAddress, UUID gatewayDeviceId,
                                              Integer measurementRange, Double tankCapacityLiters,
                                              String calibrationJson, Integer batteryLowMv) {
        if (!"fuel sensor".equalsIgnoreCase(device.getDeviceType())) return;
        Double oldCapacity=device.getTankCapacityLiters();String oldCurve=device.getFuelCalibrationJson();
        if(macAddress!=null&&!macAddress.isBlank()||device.getBleMacAddress()!=null&&!device.getBleMacAddress().isBlank()){
            device.setManufacturer("ESCORT");
            if (device.getModel() == null || device.getModel().isBlank()) device.setModel("TD-BLE");
        }
        if (macAddress != null) device.setBleMacAddress(normaliseMac(macAddress));
        int range = measurementRange == null ? 4095 : measurementRange;
        if (range != 1023 && range != 4095) throw new BadRequestException("Fuel measurement range must be 1023 or 4095");
        if (tankCapacityLiters == null || !Double.isFinite(tankCapacityLiters) || tankCapacityLiters <= 0 || tankCapacityLiters>30000) throw new BadRequestException("Tank capacity must be greater than zero and at most 30000 litres");
        int threshold = batteryLowMv == null ? 3200 : batteryLowMv;
        if (threshold < 2500 || threshold > 4000) throw new BadRequestException("Sensor battery threshold must be between 2500 and 4000 mV");
        device.setFuelMeasurementRange(range);
        device.setTankCapacityLiters(tankCapacityLiters);
        device.setFuelCalibrationJson(calibrationJson == null || calibrationJson.isBlank() ? null : calibrationJson.trim());
        device.setSensorBatteryLowMv(threshold);
        if(measurementBoundary!=null)measurementBoundary.changed(device,oldCapacity,oldCurve);
    }
    @org.springframework.beans.factory.annotation.Autowired private FuelMeasurementBoundary measurementBoundary;

    private static String normaliseMac(String value) {
        String compact = value.replaceAll("[^0-9A-Fa-f]", "").toUpperCase();
        if (compact.length() != 12) throw new BadRequestException("BLE MAC address must contain 12 hexadecimal characters");
        return compact.replaceAll("(..)(?!$)", "$1:");
    }

    private void initiateActivationIfTracker(DeviceEntity device) {
        if ((device.getOwner() != null || device.getOrganisation() != null)
                && !"dashcam".equalsIgnoreCase(device.getDeviceType())
                  && !"fuel sensor".equalsIgnoreCase(device.getDeviceType())
                  && device.getSimNumber()!=null&&!device.getSimNumber().isBlank()
                  && !java.util.Set.of("PENDING","ACTIVE").contains(java.util.Objects.toString(device.getActivationStatus(),""))) {
            device.setActivationStatus("PENDING");device.setActivationAttemptedAt(java.time.Instant.now());deviceRepository.save(device);
            CommittedEffects.run(()->activationService.initiateCheck(device));
        }
    }

    static AdminDeviceDto toDto(DeviceEntity d) {
        var org = d.getOrganisation();
        var owner = d.getOwner();
        var assignedUsers = d.getAssignedUsers().stream()
                .sorted(java.util.Comparator.comparing(u -> u.getDisplayName().toLowerCase()))
                .toList();
        return new AdminDeviceDto(
                d.getId(), d.getImei(), d.getName(),
                d.getDeviceType(), d.getFirmware(), d.getSimCard(),
                d.getSerialNo(), d.getVehiclePlate(), d.getStatus(), d.getNotes(),
                org != null ? org.getId() : null,
                org != null ? org.getName() : null,
                owner != null ? owner.getId() : null,
                owner != null ? owner.getDisplayName() : null,
                assignedUsers.stream().map(u -> u.getId()).toList(),
                assignedUsers.stream().map(u -> u.getDisplayName()).toList(),
                d.getSimNumber(),
                d.getSimApn(),
                d.getManufacturer(),
                d.getModel(),
                d.getSimIccid(),
                d.getMobileCarrier(),
                normaliseObjectIcon(d.getObjectIcon()),
                d.getSmsCommandPasswordEncrypted() != null && !d.getSmsCommandPasswordEncrypted().isBlank(),
                d.getActivationStatus(),
                d.getActivationAttempts(),
                d.getActivationAttemptedAt(),
                d.getActivationConfirmedAt(),
                d.getLastSmsReply(),
                d.isServerConfigured(),
                d.isApnConfigured(),
                d.getBleMacAddress(),
                d.getGatewayDevice() != null ? d.getGatewayDevice().getId() : null,
                d.getGatewayDevice() != null ? d.getGatewayDevice().getName() : null,
                d.getFuelMeasurementRange(),
                d.getTankCapacityLiters(),
                d.getFuelCalibrationJson(),
                d.getSensorBatteryLowMv(),
                d.getCreatedAt()
        );
    }
}
