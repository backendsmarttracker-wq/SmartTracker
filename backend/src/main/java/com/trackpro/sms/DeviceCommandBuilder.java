package com.trackpro.sms;

import com.trackpro.config.SmsProperties;
import com.trackpro.model.DeviceEntity;
import com.trackpro.security.DeviceCommandPasswordCipher;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class DeviceCommandBuilder {

    private final SmsProperties props;
    private final DeviceCommandPasswordCipher commandPasswordCipher;

    public DeviceCommandBuilder(SmsProperties props, DeviceCommandPasswordCipher commandPasswordCipher) {
        this.props = props;
        this.commandPasswordCipher = commandPasswordCipher;
    }

    public List<String> buildActivationCommands(DeviceEntity device) {
        SmsProperties.CommandProfile profile = props.commandProfileFor(device.getManufacturer(), device.getModel());
        List<String> commands = new ArrayList<>();

        String serverHost = props.getServer().getHost();
        if (serverHost != null && !serverHost.isBlank()) {
            commands.add(render(profile.getServerCommandTemplate(), device));
        }

        if (device.getSimApn() != null && !device.getSimApn().isBlank()) {
            commands.add(render(profile.getApnCommandTemplate(), device));
        }

        commands.add(render(profile.getStatusCommand(), device));
        return commands.stream().filter(s -> s != null && !s.isBlank()).toList();
    }

    public String buildImmobiliseCommand(DeviceEntity device) {
        return render(props.commandProfileFor(device.getManufacturer(), device.getModel()).getImmobiliseCommand(), device);
    }

    public String buildMobiliseCommand(DeviceEntity device) {
        return render(props.commandProfileFor(device.getManufacturer(), device.getModel()).getMobiliseCommand(), device);
    }

    /** The same engine command for the tracker's GPRS link, where no SMS login/password prefix is used. */
    public String buildGprsCommand(DeviceEntity device, boolean immobilise) {
        var profile = props.commandProfileFor(device.getManufacturer(), device.getModel());
        String template = immobilise ? profile.getImmobiliseCommand() : profile.getMobiliseCommand();
        if (template == null || template.isBlank()) return "";
        return render(template.replace("{auth}", "").replace("{password}", ""), device).trim();
    }

    private String render(String template, DeviceEntity device) {
        if (template == null || template.isBlank()) return "";
        String password = (template.contains("{password}") || template.contains("{auth}"))
                && device.getSmsCommandPasswordEncrypted() != null
                ? commandPasswordCipher.decrypt(device.getSmsCommandPasswordEncrypted())
                : "";
        String auth = password.isBlank() ? "  " : " " + password + " ";
        return template
                .replace("{password}", password)
                .replace("{auth}", auth)
                .replace("{host}", nullToEmpty(props.getServer().getHost()))
                .replace("{port}", String.valueOf(props.getServer().getTcpPort()))
                .replace("{apn}", nullToEmpty(device.getSimApn()))
                .replace("{imei}", nullToEmpty(device.getImei()))
                .replace("{manufacturer}", nullToEmpty(device.getManufacturer()))
                .replace("{model}", nullToEmpty(device.getModel()));
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
