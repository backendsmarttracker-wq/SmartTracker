package com.trackpro.config;

import org.eclipse.paho.client.mqttv3.IMqttClient;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(prefix = "trackpro.telemetry.mqtt", name = "enabled", havingValue = "true")
public class MqttConfig {

    private static final Logger log = LoggerFactory.getLogger(MqttConfig.class);

    @Bean(destroyMethod = "disconnect")
    public IMqttClient mqttClient(TelemetryProperties props) throws MqttException {
        TelemetryProperties.Mqtt cfg = props.mqtt();
        if(cfg.username()==null||cfg.username().isBlank()||cfg.password()==null||cfg.password().isBlank())
            throw new IllegalStateException("TRACKPRO_MQTT_USER and TRACKPRO_MQTT_PASS are required when MQTT is enabled");
        if(!"trackpro/devices".equals(cfg.topicPrefix()))
            throw new IllegalStateException("TRACKPRO_MQTT_TOPIC_PREFIX must match the reviewed broker ACL");
        if(!"smarttracker-api".equals(cfg.username()))throw new IllegalStateException("TRACKPRO_MQTT_USER must match the API broker ACL account");
        final java.net.URI broker;
        try{broker=java.net.URI.create(cfg.brokerUrl());}catch(IllegalArgumentException malformed){throw new IllegalStateException("Invalid TRACKPRO_MQTT_BROKER");}
        if(broker.getHost()==null||broker.getUserInfo()!=null||broker.getQuery()!=null||broker.getFragment()!=null||broker.getPath()!=null&&!broker.getPath().isEmpty()
                ||!("ssl".equals(broker.getScheme())||"tcp".equals(broker.getScheme())&&java.util.Set.of("mosquitto","localhost","127.0.0.1","[::1]").contains(broker.getHost())))
            throw new IllegalStateException("TRACKPRO_MQTT_BROKER requires TLS outside the private broker or loopback");
        MqttClient client = new MqttClient(cfg.brokerUrl(), cfg.clientId());
        // Bound broker acknowledgement waits, including during a broker outage.
        client.setTimeToWait(2000);

        MqttConnectOptions options = new MqttConnectOptions();
        options.setCleanSession(false);
        options.setAutomaticReconnect(true);
        options.setConnectionTimeout(10);
        options.setKeepAliveInterval(30);
        options.setHttpsHostnameVerificationEnabled(true);
        options.setUserName(cfg.username());
        options.setPassword(cfg.password().toCharArray());

        try {
            client.connect(options);
            log.info("MQTT connected to {}", cfg.brokerUrl());
        } catch (MqttException e) {
            log.error("Failed to connect to MQTT broker {}: {}", cfg.brokerUrl(), e.getMessage());
            throw e;
        }
        return client;
    }
}
