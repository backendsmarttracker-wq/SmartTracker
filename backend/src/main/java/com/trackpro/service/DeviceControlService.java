package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import com.trackpro.sms.DeviceCommandBuilder;
import com.trackpro.sms.SmsService;
import com.trackpro.sms.dto.SmsDeliveryStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class DeviceControlService {
    private final DeviceDirectoryService directory;
    private final TelemetryEventRepository telemetry;
    private final DeviceCommandBuilder commands;
    private final SmsService sms;
    private final com.trackpro.licensing.DeviceLicenceGate licences;
    @org.springframework.beans.factory.annotation.Autowired private DeviceCommandLedger ledger;

    public DeviceControlService(DeviceDirectoryService directory, TelemetryEventRepository telemetry,
                                DeviceCommandBuilder commands, SmsService sms, com.trackpro.licensing.DeviceLicenceGate licences) {
        this.directory = directory;
        this.telemetry = telemetry;
        this.commands = commands;
        this.sms = sms;
        this.licences = licences;
    }

    public Map<String, Object> immobilise(UUID deviceId) {
        return immobilise(deviceId,UUID.randomUUID());
    }
    public Map<String,Object> immobilise(UUID deviceId,UUID key){
        DeviceEntity device = accessibleDevice(deviceId);
        var reports=telemetry.findByDeviceIdOrderByReceivedAtDesc(deviceId,org.springframework.data.domain.PageRequest.of(0,2)).getContent();
        Instant now=Instant.now();
        if(reports.size()!=2||reports.stream().anyMatch(report->!stationary(report,now))
                ||!reports.get(0).getEventTime().isAfter(reports.get(1).getEventTime()))
            throw new BadRequestException("Immobilisation needs two recent GPS reports showing the vehicle stopped with ignition off");
        return send(device, commands.buildImmobiliseCommand(device), "IMMOBILISE",key);
    }

    public Map<String, Object> mobilise(UUID deviceId) {
        return mobilise(deviceId,UUID.randomUUID());
    }
    public Map<String,Object> mobilise(UUID deviceId,UUID key){
        DeviceEntity device = accessibleDevice(deviceId);
        return send(device, commands.buildMobiliseCommand(device), "MOBILISE",key);
    }

    private Map<String, Object> send(DeviceEntity device, String command, String action,UUID key) {
        if (device.getSimNumber() == null || device.getSimNumber().isBlank()) {
            throw new BadRequestException("The asset has no SIM phone number configured");
        }
        if (command == null || command.isBlank()) throw new BadRequestException(action + " is not configured for this device model");
        if(ledger!=null){
            var claim=ledger.begin(key,CurrentUser.userId(),device.getId(),action);
            if(!claim.created())return Map.of("deviceId",device.getId(),"action",action,"status",claim.status(),"messageId",claim.messageId(),"requestId",key,"message","Existing command submission; do not resend while its outcome is unconfirmed");
        }
        com.trackpro.sms.dto.OutboundSmsResult result;
        try{result=sms.sendOnce(device.getSimNumber(),command,device.getImei());if(result==null)throw new IllegalStateException("Missing provider outcome");}
        catch(RuntimeException uncertain){
            if(ledger!=null)ledger.finish(key,"UNCONFIRMED",null);
            throw new BadRequestException("Command submission is unconfirmed. Verify its outcome before sending another command.");
        }
        if(ledger!=null)ledger.finish(key,result.status().name(),result.messageId());
        if (result.status() == SmsDeliveryStatus.FAILED) throw new BadRequestException("The command could not be sent");
        return Map.of("deviceId", device.getId(), "action", action, "status", result.status().name(),
                "messageId", result.messageId() == null ? "" : result.messageId(),"requestId",key,
                "message", "Command submitted; delivery does not confirm that the device applied it");
    }

    private DeviceEntity accessibleDevice(UUID deviceId) {
        DeviceEntity device = directory.require(deviceId,com.trackpro.security.PlatformCapability.DEVICE_MANAGE);
        licences.require(deviceId,"control");
        if ("fuel sensor".equalsIgnoreCase(device.getDeviceType()) || "dashcam".equalsIgnoreCase(device.getDeviceType())) {
            throw new BadRequestException("This device type cannot be immobilised");
        }
        return device;
    }
    private static boolean stationary(com.trackpro.model.TelemetryEvent report,Instant now){
        if(report.getReceivedAt()==null||report.getEventTime()==null)return false;
        long received=Duration.between(report.getReceivedAt(),now).getSeconds(),event=Duration.between(report.getEventTime(),now).getSeconds();
        Double speed=report.getSpeedKph(),lat=report.getLatitude(),lon=report.getLongitude();
        return received>=-30&&received<=180&&event>=-30&&event<=180&&speed!=null&&Double.isFinite(speed)&&speed>=0&&speed<=1
                &&Boolean.FALSE.equals(report.getIgnition())&&lat!=null&&lon!=null&&Double.isFinite(lat)&&Double.isFinite(lon)&&Math.abs(lat)<=90&&Math.abs(lon)<=180
                &&(report.getSatellites()==null||report.getSatellites()>=4);
    }
}
