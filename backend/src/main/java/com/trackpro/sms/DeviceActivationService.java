package com.trackpro.sms;

import com.trackpro.config.SmsProperties;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.sms.dto.DeviceActivationEvent;
import com.trackpro.sms.dto.DeviceStatusReply;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeviceActivationService {

    private static final Logger log = LoggerFactory.getLogger(DeviceActivationService.class);
    /** Redis correlation key prefix: normalised SIM number to the IMEI with an activation check in flight. */
    public static final String REDIS_PREFIX = "device:activation:pending:";

    private final SmsService smsService;
    private final DeviceRepository deviceRepository;
    private final StringRedisTemplate redis;
    private final SimpMessagingTemplate ws;
    private final InboundSmsParser parser;
    private final SmsProperties props;
    private final SmsPhoneNumberNormalizer phoneNumberNormalizer;
    private final DeviceCommandBuilder commandBuilder;

    public DeviceActivationService(SmsService smsService,
                                   DeviceRepository deviceRepository,
                                   StringRedisTemplate redis,
                                   SimpMessagingTemplate ws,
                                   InboundSmsParser parser,
                                   SmsProperties props,
                                   SmsPhoneNumberNormalizer phoneNumberNormalizer,
                                   DeviceCommandBuilder commandBuilder) {
        this.smsService = smsService;
        this.deviceRepository = deviceRepository;
        this.redis = redis;
        this.ws = ws;
        this.parser = parser;
        this.props = props;
        this.phoneNumberNormalizer = phoneNumberNormalizer;
        this.commandBuilder = commandBuilder;
    }

    @Async("smsExecutor")
    public void initiateCheck(DeviceEntity device) {
        if (device.getSimNumber() == null || device.getSimNumber().isBlank()) {
            log.warn("Activation skipped for IMEI {} — no SIM number recorded", device.getImei());
            return;
        }

        try {
            Instant started=Instant.now();
            UUID account=device.getOrganisation()==null?null:device.getOrganisation().getId();
            boolean correlationRegistered=false;
            for (String command : commandBuilder.buildActivationCommands(device)) {
                var current=deviceRepository.findById(device.getId()).orElse(null);
                if(current==null||!java.util.Objects.equals(account,current.getOrganisation()==null?null:current.getOrganisation().getId())||!java.util.Objects.equals(device.getSimNumber(),current.getSimNumber()))return;
                if(!correlationRegistered){
                    redis.opsForValue().set(REDIS_PREFIX+phoneNumberNormalizer.normalise(device.getSimNumber()),device.getImei(),Duration.ofMinutes(props.getActivation().getTimeoutMinutes()));
                    correlationRegistered=true;
                }
                var result=smsService.send(device.getSimNumber(), command, device.getImei());
                if(result.status()==com.trackpro.sms.dto.SmsDeliveryStatus.FAILED)throw new IllegalStateException("Activation submission failed");
                Thread.sleep(5_000);
            }

            if (props.getServer().getHost() != null && !props.getServer().getHost().isBlank()) {
                device.setServerConfigured(true);
            }
            if (device.getSimApn() != null && !device.getSimApn().isBlank()) {
                device.setApnConfigured(true);
            }

            int updated=deviceRepository.recordActivationPending(device.getId(),account,device.getSimNumber(),started,device.isServerConfigured(),device.isApnConfigured());
            if(updated==0)return;

            log.info("Activation check initiated for IMEI {} SIM {}", device.getImei(), device.getSimNumber());

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Activation check interrupted for IMEI {}", device.getImei());
        } catch (Exception e) {
            log.warn("Activation check failed for device {} ({})", device.getId(),e.getClass().getSimpleName());
        }
    }

    /** Removes a pending reply correlation after commit, e.g. when the SIM changes or the device changes account. */
    public void forgetPending(String simNumber) {
        if (simNumber == null || simNumber.isBlank()) return;
        com.trackpro.service.CommittedEffects.run(() -> forgetPendingNow(simNumber));
    }

    /** Immediate variant for callers already running after commit (synchronizations cannot be registered there). */
    public void forgetPendingNow(String simNumber) {
        if (simNumber == null || simNumber.isBlank()) return;
        redis.delete(REDIS_PREFIX + phoneNumberNormalizer.normalise(simNumber));
    }

    /**
     * Applies a reply only when it comes from the device's current SIM while its activation check is PENDING.
     * Anything else is ignored (and its stale correlation removed) so a recycled SIM or transferred device cannot
     * change another account's activation state.
     *
     * @return true when the reply was accepted for this device
     */
    @Transactional
    public boolean handleActivationReply(String imei, String sender, String rawReplyText) {
        DeviceEntity device = deviceRepository.findActivationDevice(imei).orElse(null);
        if (device == null) {
            log.warn("Ignoring activation reply: correlated device is no longer registered");
            forgetPending(sender);
            return false;
        }
        if (!DeviceActivationStatus.PENDING.name().equals(device.getActivationStatus())) {
            log.warn("Ignoring activation reply for device {}: activation is {}, not PENDING", device.getId(), device.getActivationStatus());
            forgetPending(sender);
            return false;
        }
        String current = device.getSimNumber() == null || device.getSimNumber().isBlank() ? null : phoneNumberNormalizer.normalise(device.getSimNumber());
        if (sender == null || current == null || !current.equals(phoneNumberNormalizer.normalise(sender))) {
            log.warn("Ignoring activation reply for device {}: sender is not the device's current SIM", device.getId());
            forgetPending(sender);
            return false;
        }

        DeviceStatusReply reply = parser.parse(rawReplyText, device.getManufacturer());

        boolean gpsOk    = Boolean.TRUE.equals(reply.gpsFixed()) && reply.latitude() != null && reply.longitude()!=null
            && Double.isFinite(reply.latitude())&&Double.isFinite(reply.longitude())&&Math.abs(reply.latitude())<=90&&Math.abs(reply.longitude())<=180;
        boolean signalOk = reply.gsmSignalBars() != null && reply.gsmSignalBars() >= 2;
        boolean healthy  = gpsOk && signalOk;

        device.setLastSmsReply(rawReplyText);

        if (healthy) {
            device.setActivationStatus(DeviceActivationStatus.ACTIVE.name());
            device.setActivationConfirmedAt(Instant.now());
            deviceRepository.save(device);
            // The SMS reply has no trustworthy capture timestamp. Wait for actual tracker telemetry for live position.

            broadcastActivation(imei, DeviceActivationStatus.ACTIVE.name(), reply);
            log.info("Device IMEI {} ACTIVE — lat={} lon={} gsm={}", imei, reply.latitude(), reply.longitude(), reply.gsmSignalBars());
        } else {
            device.setActivationStatus(DeviceActivationStatus.MISCONFIGURED.name());
            deviceRepository.save(device);

            broadcastActivation(imei, DeviceActivationStatus.MISCONFIGURED.name(), reply);
            log.warn("Device IMEI {} MISCONFIGURED — gpsOk={} signalOk={}", imei, gpsOk, signalOk);
        }

        forgetPending(device.getSimNumber());
        return true;
    }

    private void broadcastActivation(String imei, String status, DeviceStatusReply reply) {
        try {
            com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/admin/device-activation",
                    new DeviceActivationEvent(imei, status, reply)));
        } catch (Exception e) {
            log.warn("WebSocket broadcast failed for IMEI {}: {}", imei, e.getMessage());
        }
    }

}
