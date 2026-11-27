package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import com.trackpro.model.DeviceCommand;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceCommandRepository;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import com.trackpro.security.PlatformCapability;
import com.trackpro.telemetry.netty.CommandCodec;
import com.trackpro.telemetry.netty.DeviceSessions;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Text commands sent over the tracker's GPRS link (GT06 0x80, Teltonika Codec 12), with the device's reply.
 * Engine cut/restore are deliberately not available here: they go through the engine-control endpoints, which
 * require password confirmation and a stopped vehicle. Server/APN/password changes and commands that can lock or
 * wipe a tracker are refused: those are done by SMS following the device setup guide.
 */
@Service
public class DeviceCommandService {
    static final Duration REPLY_WINDOW = Duration.ofMinutes(2);
    private static final Pattern PRINTABLE = Pattern.compile("[ -~]{1,160}");
    private static final Pattern BLOCKED = Pattern.compile(
            "(?i)(lockip|factory|format|adminip|begin\\d|\\bapn\\b|setparam\\s+20(0[1-6])|relay|setdigout|dyd|hfyd|"
            + "password|\\bpwd\\b|\\bip,|domain|reset\\s*all|^\\s*server\\s*,)");

    public record Preset(String id, String label, String gt06, String teltonika, boolean interval) {
        String commandFor(DeviceSessions.Protocol protocol) { return protocol == DeviceSessions.Protocol.TELTONIKA ? teltonika : gt06; }
    }

    public static final List<Preset> PRESETS = List.of(
            new Preset("location", "Request location", "WHERE#", "getgps", false),
            new Preset("status", "Device status", "STATUS#", "getstatus", false),
            new Preset("settings", "Current settings", "PARAM#", "getinfo", false),
            new Preset("server", "Server address", "SERVER#", "getparam 2004", false),
            new Preset("version", "Firmware version", "VERSION#", "getver", false),
            new Preset("interval", "Set report interval", "TIMER,{seconds},300#", "setparam 10050:{seconds}", true),
            new Preset("restart", "Restart device", "RESET#", "cpureset", false));

    public record PresetView(String id, String label, String command, boolean interval) {}
    public record CommandView(UUID id, String label, String command, String transport, String status, String reply,
                              Instant createdAt, Instant repliedAt, String sentBy) {}
    public record Overview(boolean online, String protocol, List<PresetView> presets, List<CommandView> history) {}

    private final DeviceDirectoryService directory;
    private final com.trackpro.licensing.DeviceLicenceGate licences;
    private final DeviceCommandRepository commands;
    private final DeviceRepository devices;
    private final UserRepository users;
    private final SecureRandom random = new SecureRandom();
    private final AtomicInteger serial = new AtomicInteger(1);
    private final ExecutorService replies = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "device-command-replies");
        thread.setDaemon(true);
        return thread;
    });

    public DeviceCommandService(DeviceDirectoryService directory, com.trackpro.licensing.DeviceLicenceGate licences,
                                DeviceCommandRepository commands, DeviceRepository devices, UserRepository users) {
        this.directory = directory;
        this.licences = licences;
        this.commands = commands;
        this.devices = devices;
        this.users = users;
    }

    @PostConstruct
    void listen() { DeviceSessions.onReply((imei, reply) -> replies.execute(() -> recordReply(imei, reply))); }

    @PreDestroy
    void stop() {
        DeviceSessions.onReply(null);
        replies.shutdownNow();
    }

    public Overview overview(UUID deviceId) {
        DeviceEntity device = directory.require(deviceId, PlatformCapability.DEVICE_MANAGE);
        if(gatewayDevice(deviceId)){
            boolean supported=gatewayCommands.supports(deviceId,"custom");
            DeviceSessions.Protocol family="teltonika".equals(device.getProtocol())?DeviceSessions.Protocol.TELTONIKA:"gt06".equals(device.getProtocol())?DeviceSessions.Protocol.GT06:null;
            List<PresetView> presets=supported&&family!=null?PRESETS.stream().map(p->new PresetView(p.id(),p.label(),p.commandFor(family),p.interval())).toList():List.of();
            return new Overview(supported&&gatewayCommands.online(deviceId),"TRACCAR_"+String.valueOf(device.getProtocol()).toUpperCase(),presets,history(deviceId));
        }
        Optional<DeviceSessions.Protocol> protocol = DeviceSessions.online(device.getImei());
        DeviceSessions.Protocol shown = protocol.orElse(DeviceSessions.Protocol.GT06);
        List<PresetView> presets = PRESETS.stream().map(p -> new PresetView(p.id(), p.label(), p.commandFor(shown), p.interval())).toList();
        return new Overview(protocol.isPresent(), protocol.map(Enum::name).orElse(null), presets, history(device.getId()));
    }

    public CommandView send(UUID deviceId, String presetId, String text, Integer intervalSeconds) {
        DeviceEntity device = directory.require(deviceId, PlatformCapability.DEVICE_MANAGE);
        licences.require(deviceId, "control");
        if(gatewayDevice(deviceId)){
            String label="Custom command",command=text;
            if(presetId!=null&&!presetId.isBlank()){
                DeviceSessions.Protocol family="teltonika".equals(device.getProtocol())?DeviceSessions.Protocol.TELTONIKA:"gt06".equals(device.getProtocol())?DeviceSessions.Protocol.GT06:null;
                if(family==null)throw new BadRequestException("Use a documented custom command for this tracker protocol");
                Preset preset=PRESETS.stream().filter(p->p.id().equals(presetId)).findFirst().orElseThrow(()->new BadRequestException("Unknown command"));
                command=preset.commandFor(family);label=preset.label();if(preset.interval()){
                    if(intervalSeconds==null||intervalSeconds<10||intervalSeconds>3600)throw new BadRequestException("Choose 10–3600 seconds");command=command.replace("{seconds}",String.valueOf(intervalSeconds));}
            }else validateCustom(text);
            return dispatchGateway(device,label,command,"custom");
        }
        if (presetId == null || presetId.isBlank()) validateCustom(text);
        DeviceSessions.Protocol protocol = DeviceSessions.online(device.getImei()).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.CONFLICT, "This tracker is not connected right now. Commands travel over its data connection; try again when it is online."));
        String label;
        String command;
        if (presetId != null && !presetId.isBlank()) {
            Preset preset = PRESETS.stream().filter(p -> p.id().equals(presetId)).findFirst()
                    .orElseThrow(() -> new BadRequestException("Unknown command"));
            command = preset.commandFor(protocol);
            if (preset.interval()) {
                if (intervalSeconds == null || intervalSeconds < 10 || intervalSeconds > 3600)
                    throw new BadRequestException("Choose a report interval between 10 and 3600 seconds");
                command = command.replace("{seconds}", String.valueOf(intervalSeconds));
            }
            label = preset.label();
        } else {
            command = text.trim();
            label = "Custom command";
        }
        return dispatch(device, protocol, label, command);
    }

    static void validateCustom(String text) {
        String command = text == null ? "" : text.trim();
        if (!PRINTABLE.matcher(command).matches()) throw new BadRequestException("Enter a command of up to 160 plain characters");
        if (BLOCKED.matcher(command).find())
            throw new BadRequestException("Engine, server, APN, password, lock and factory commands cannot be sent here. "
                    + "Use Immobilise/Restore for the engine, and SMS for server or APN changes.");
    }

    /** Sends an already-authorised engine command over GPRS (used by the engine-control service). */
    public Optional<CommandView> sendEngineCommand(DeviceEntity device, String label, String command) {
        if(gatewayDevice(device.getId())){
            String type="Engine cut (immobilise)".equals(label)?"engineStop":"engineResume";
            var sent=dispatchGateway(device,label,type,type);
            if(!"ACCEPTED".equals(sent.status()))throw new IllegalStateException("Gateway command submission is unconfirmed");
            return Optional.of(sent);
        }
        return DeviceSessions.online(device.getImei()).map(protocol -> dispatch(device, protocol, label, command));
    }
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.jdbc.core.JdbcTemplate gatewayJdbc;
    @org.springframework.beans.factory.annotation.Value("${trackpro.gateway.enabled:false}") private boolean gatewayEnabled;
    private boolean gatewayDevice(UUID id){return gatewayEnabled&&Boolean.TRUE.equals(gatewayJdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM tracking_gateway_devices WHERE device_id=? AND activated_at IS NOT NULL)",Boolean.class,id));}
    public boolean gatewaySelected(UUID id){return gatewayDevice(id);}
    public boolean online(DeviceEntity device){return gatewayDevice(device.getId())?gatewayCommands.online(device.getId()):DeviceSessions.online(device.getImei()).isPresent();}
    public String gatewayEngineCommand(UUID id,boolean stop){String type=stop?"engineStop":"engineResume";if(!gatewayCommands.supports(id,type))throw new BadRequestException("Engine control is not supported by this tracker protocol");return type;}
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.gateway.GatewayCommandTransport gatewayCommands;
    private CommandView dispatchGateway(DeviceEntity device,String label,String command,String type){
        var row=new DeviceCommand();row.setId(UUID.randomUUID());row.setDeviceId(device.getId());row.setActorId(CurrentUser.userId());
        row.setLabel(label);row.setCommandText(command);row.setTransport("TRACCAR");row.setCreatedAt(Instant.now());row.setStatus("UNCONFIRMED");commands.saveAndFlush(row);
        try{gatewayCommands.send(device.getId(),type,command);row.setStatus("ACCEPTED");}
        catch(org.springframework.web.client.RestClientResponseException rejected){row.setStatus("FAILED");}
        catch(RuntimeException uncertain){row.setStatus("UNCONFIRMED");}
        commands.save(row);return view(row,Map.of());
    }

    private CommandView dispatch(DeviceEntity device, DeviceSessions.Protocol protocol, String label, String command) {
        int flag = random.nextInt(Integer.MAX_VALUE);
        byte[] packet = protocol == DeviceSessions.Protocol.TELTONIKA
                ? CommandCodec.teltonika(command)
                : CommandCodec.gt06(command, flag, serial.getAndUpdate(n -> n >= 0xFFFF ? 1 : n + 1));
        DeviceCommand row = new DeviceCommand();
        row.setId(UUID.randomUUID());
        row.setDeviceId(device.getId());
        row.setActorId(CurrentUser.userId());
        row.setLabel(label);
        row.setCommandText(command);
        row.setTransport("GPRS");
        row.setServerFlag(protocol == DeviceSessions.Protocol.GT06 ? flag : null);
        row.setCreatedAt(Instant.now());
        row.setStatus(DeviceSessions.send(device.getImei(), packet) ? "SENT" : "FAILED");
        commands.save(row);
        if ("FAILED".equals(row.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The tracker disconnected before the command could be sent. Try again.");
        return view(row, Map.of());
    }

    public List<CommandView> history(UUID deviceId) {
        List<DeviceCommand> rows = commands.findByDeviceIdOrderByCreatedAtDesc(deviceId, PageRequest.of(0, 25));
        Map<UUID, String> names = new HashMap<>();
        users.findAllById(rows.stream().map(DeviceCommand::getActorId).filter(java.util.Objects::nonNull).distinct().toList())
                .forEach(user -> names.put(user.getId(), user.getDisplayName()));
        return rows.stream().map(row -> view(row, names)).toList();
    }

    void recordReply(String imei, DeviceSessions.Reply reply) {
        devices.findByImei(imei).ifPresent(device -> {
            Instant now = Instant.now();
            List<DeviceCommand> waiting = commands.findByDeviceIdAndStatusOrderByCreatedAtDesc(device.getId(), "SENT", PageRequest.of(0, 10));
            Optional<DeviceCommand> match = waiting.stream()
                    .filter(row -> reply.serverFlag() == null || reply.serverFlag().equals(row.getServerFlag()))
                    .filter(row -> row.getCreatedAt().isAfter(now.minus(REPLY_WINDOW.multipliedBy(5))))
                    .findFirst();
            match.ifPresent(row -> {
                row.setStatus("REPLIED");
                row.setReply(reply.text().length() > 2000 ? reply.text().substring(0, 2000) : reply.text());
                row.setRepliedAt(now);
                commands.save(row);
            });
        });
    }

    private static CommandView view(DeviceCommand row, Map<UUID, String> names) {
        String status = "SENT".equals(row.getStatus()) && row.getCreatedAt().isBefore(Instant.now().minus(REPLY_WINDOW))
                ? "NO_REPLY" : row.getStatus();
        return new CommandView(row.getId(), row.getLabel(), row.getCommandText(), row.getTransport(), status, row.getReply(),
                row.getCreatedAt(), row.getRepliedAt(), row.getActorId() == null ? null : names.get(row.getActorId()));
    }
}
