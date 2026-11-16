package com.trackpro.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * After a committed ownership transfer: clear the retained MQTT telemetry message (so a new subscriber cannot read the
 * previous owner's last position), retire the activation-reply correlation and revoke outstanding camera upload grants.
 */
@Component
public class DeviceTransferEffects {
    private static final Logger log=LoggerFactory.getLogger(DeviceTransferEffects.class);
    private final ObjectProvider<com.trackpro.telemetry.MqttOutboundPublisher> mqtt;
    private final ObjectProvider<com.trackpro.sms.DeviceActivationService> activation;
    private final ObjectProvider<com.trackpro.mettax.MettaFiles> cameraFiles;
    public DeviceTransferEffects(ObjectProvider<com.trackpro.telemetry.MqttOutboundPublisher> mqtt,
                                 ObjectProvider<com.trackpro.sms.DeviceActivationService> activation,
                                 ObjectProvider<com.trackpro.mettax.MettaFiles> cameraFiles){
        this.mqtt=mqtt;this.activation=activation;this.cameraFiles=cameraFiles;
    }
    @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT,fallbackExecution=true)
    public void transferred(DeviceTransferred event){
        run("retained telemetry",()->{var publisher=mqtt.getIfAvailable();if(publisher!=null)publisher.clearRetained(event.deviceId(),"telemetry");});
        run("activation correlation",()->{var service=activation.getIfAvailable();if(service!=null)service.forgetPendingNow(event.simNumber());});
        run("camera upload grants",()->{var files=cameraFiles.getIfAvailable();if(files!=null)files.revoke(event.deviceId());});
    }
    private static void run(String effect,Runnable action){
        try{action.run();}catch(RuntimeException unavailable){log.warn("Transfer effect '{}' unavailable ({})",effect,unavailable.getClass().getSimpleName());}
    }
}
