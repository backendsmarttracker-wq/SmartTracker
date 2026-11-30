package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.licensing.LicenceGateway;
import com.trackpro.licensing.LicencePlan;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.security.AccountStatus;
import com.trackpro.security.PlatformCapability;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Vehicle to account links.
 * Secondary: the linked account can see the vehicle (map, history, alerts, reports); the owner keeps ownership and pays the seat.
 * Primary: ownership moves, and a free seat of the same plan in the destination account is used in the same transaction.
 */
@Service
public class DeviceAccountLinkService {
    public enum Mode { SECONDARY, PRIMARY }
    public record Link(UUID organisationId, String name, String status) {}
    public record Overview(UUID deviceId, UUID ownerId, String ownerName, String plan, String planName, List<Link> secondary) {}

    private final DeviceDirectoryService directory;
    private final DeviceRepository devices;
    private final OrganisationRepository accounts;
    private final AdminDeviceService admin;
    private final LicenceGateway licences;
    private final NamedParameterJdbcTemplate jdbc;
    private final DeviceAccountLinks cache;

    public DeviceAccountLinkService(DeviceDirectoryService directory, DeviceRepository devices, OrganisationRepository accounts,
            AdminDeviceService admin, LicenceGateway licences, NamedParameterJdbcTemplate jdbc, DeviceAccountLinks cache) {
        this.directory = directory; this.devices = devices; this.accounts = accounts; this.admin = admin;
        this.licences = licences; this.jdbc = jdbc; this.cache = cache;
    }

    @Transactional(readOnly = true)
    public Overview overview(UUID deviceId) {
        DeviceEntity device = directory.require(deviceId, PlatformCapability.DEVICE_READ);
        String plan = licences.currentPlan(deviceId).orElse(null);
        List<Link> links = jdbc.query("""
                SELECT o.id,o.name,o.status FROM device_account_links l JOIN organisations o ON o.id=l.organisation_id
                WHERE l.device_id=:id ORDER BY lower(o.name),o.id
                """, Map.of("id", deviceId), (row, index) -> new Link(row.getObject("id", UUID.class), row.getString("name"),
                row.getString("status")));
        OrganisationEntity owner = device.getOrganisation();
        return new Overview(deviceId, owner == null ? null : owner.getId(), owner == null ? null : owner.getName(), plan,
                plan == null ? null : label(plan), links);
    }

    @Transactional
    public Overview link(UUID deviceId, UUID accountId, Mode mode) {
        if (accountId == null) throw new BadRequestException("Choose an account");
        if (mode == null) throw new BadRequestException("Choose primary or secondary");
        DeviceEntity device = directory.require(deviceId, PlatformCapability.DEVICE_MANAGE);
        OrganisationEntity target = activeTarget(accountId);
        if (device.getOrganisation() != null && accountId.equals(device.getOrganisation().getId()))
            throw new BadRequestException(target.getName() + " already owns this vehicle");
        if ("fuel sensor".equalsIgnoreCase(device.getDeviceType()) || device.getGatewayDevice() != null)
            throw new BadRequestException("Link the vehicle's main tracker; its accessories follow it");
        if (mode == Mode.SECONDARY) {
            if (device.getLinkedAccounts().stream().noneMatch(account -> account.getId().equals(accountId))) {
                device.getLinkedAccounts().add(target);
                devices.save(device);
            }
        } else {
            String plan = licences.currentPlan(deviceId).orElseThrow(() ->
                    new BadRequestException("This vehicle has no licence seat to move. Assign a licence first, or link the account as secondary."));
            UUID pack = licences.availablePack(accountId, plan).orElseThrow(() -> new BadRequestException(
                    target.getName() + " has no free " + label(plan) + " seat. Link it as secondary, or delegate a seat to the account first."));
            device.getLinkedAccounts().removeIf(account -> account.getId().equals(accountId));
            devices.saveAndFlush(device);
            admin.assignOrganisation(deviceId, accountId);
            devices.flush();
            licences.assign(pack, deviceId, false);
        }
        cache.evict(deviceId);
        return overview(deviceId);
    }

    @Transactional
    public Overview unlink(UUID deviceId, UUID accountId) {
        DeviceEntity device = directory.require(deviceId, PlatformCapability.DEVICE_MANAGE);
        if (!device.getLinkedAccounts().removeIf(account -> account.getId().equals(accountId)))
            throw new NotFoundException("This account is not linked to the vehicle");
        devices.save(device);
        cache.evict(deviceId);
        return overview(deviceId);
    }

    /** Registration when the chosen account has no free seat: the registering account owns the vehicle and the chosen one sees it. */
    @Transactional
    public void linkOnRegistration(DeviceEntity device, UUID accountId) {
        if (accountId == null || device.getOrganisation() == null || accountId.equals(device.getOrganisation().getId())) return;
        device.getLinkedAccounts().add(activeTarget(accountId));
        devices.save(device);
        cache.evict(device.getId());
    }

    private OrganisationEntity activeTarget(UUID accountId) {
        directory.requireAccount(accountId, PlatformCapability.DEVICE_MANAGE);
        OrganisationEntity target = accounts.findById(accountId).orElseThrow(() -> new NotFoundException("Account not found"));
        if (!AccountStatus.operational(target.getStatus())) throw new BadRequestException(target.getName() + " is not active");
        return target;
    }

    private static String label(String plan) {
        try { return LicencePlan.parse(plan).label(); } catch (RuntimeException unknown) { return plan; }
    }
}
