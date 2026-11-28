package com.trackpro.history;

import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.PlaybackSample;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.security.PlatformCapability;
import com.trackpro.service.DeviceDirectoryService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;

/**
 * The one access path for a vehicle's recorded route: object access, the account selection and the history licence
 * are checked, in that order, before any position is read. Replay, its events and every download go through it.
 */
public final class PlaybackReader {
    public static final int SCAN_LIMIT = 200_000;
    public static final Duration MAX_RANGE = Duration.ofDays(31);

    public record Loaded(DeviceEntity device, List<PlaybackSample> samples, boolean truncated) {}

    private final DeviceDirectoryService directory;
    private final TelemetryEventRepository telemetry;
    private final DeviceLicenceGate licences;

    public PlaybackReader(DeviceDirectoryService directory, TelemetryEventRepository telemetry, DeviceLicenceGate licences) {
        this.directory = directory;
        this.telemetry = telemetry;
        this.licences = licences;
    }

    public static void checkRange(Instant from, Instant to) {
        if (from == null || to == null || !from.isBefore(to)) throw new BadRequestException("Playback start must be before end");
        if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) throw new BadRequestException("Playback range cannot exceed 31 days");
    }

    /** Checks access to the vehicle for the selected accounts and its history licence; reads nothing else. */
    public DeviceEntity authorise(UUID deviceId, List<UUID> organisationId) {
        directory.validateSelection(organisationId);
        var device = directory.require(deviceId, PlatformCapability.DEVICE_READ);
        if (organisationId != null && (organisationId.size() > 1000 || device.getOrganisation() == null
                || !organisationId.contains(device.getOrganisation().getId())))
            throw new NotFoundException("Device is outside the selected accounts");
        licences.require(deviceId, "history");
        return device;
    }

    /** Every valid fix in the period (up to the scan limit), in time order. */
    public Loaded load(UUID deviceId, Instant from, Instant to, List<UUID> organisationId) {
        var device = authorise(deviceId, organisationId);
        var loaded = telemetry.findPlaybackSamples(deviceId, from, to, PageRequest.of(0, SCAN_LIMIT + 1));
        boolean truncated = loaded.size() > SCAN_LIMIT;
        var samples = loaded.stream().limit(SCAN_LIMIT).filter(RouteAnalysis::validFix).toList();
        return new Loaded(device, samples, truncated);
    }
}
