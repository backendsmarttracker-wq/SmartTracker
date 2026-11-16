package com.trackpro.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.config.TelemetryProperties;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.eclipse.paho.client.mqttv3.IMqttClient;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Best-effort notifications; committed database records remain the source of truth. */
@Component
public class MqttOutboundPublisher {
  private static final Logger log = LoggerFactory.getLogger(MqttOutboundPublisher.class);
  private final Optional<IMqttClient> client;
  private final TelemetryProperties properties;
  private final ObjectMapper mapper;
  private final ThreadPoolExecutor worker =
      new ThreadPoolExecutor(
          1,
          1,
          0,
          TimeUnit.SECONDS,
          new ArrayBlockingQueue<>(1000),
          task -> {
            Thread thread = new Thread(task, "mqtt-outbound");
            thread.setDaemon(true);
            return thread;
          },
          new ThreadPoolExecutor.AbortPolicy());

  public MqttOutboundPublisher(
      Optional<IMqttClient> client, TelemetryProperties properties, ObjectMapper mapper) {
    this.client = client;
    this.properties = properties;
    this.mapper = mapper;
  }

  public void publish(UUID device, String kind, Object payload) {
    if (!properties.mqtt().enabled() || client.isEmpty()) return;
    final MqttMessage message;
    try {
      message =
          new MqttMessage(mapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8));
      message.setQos(1);
      message.setRetained("telemetry".equals(kind));
    } catch (Exception ex) {
      log.warn("Could not serialize MQTT notification for device {}", device, ex);
      return;
    }
    Runnable enqueue =
        () -> {
          try {
            worker.execute(
                () -> {
                  try {
                    client
                        .get()
                        .publish(
                            properties.mqtt().topicPrefix() + "/" + device + "/" + kind, message);
                  } catch (Exception ex) {
                    log.warn("MQTT notification failed for device {}: {}", device, ex.getMessage());
                  }
                });
          } catch (RejectedExecutionException ex) {
            // Never run network I/O on the submitting transaction thread when the queue is full.
            log.warn(
                "MQTT notification queue unavailable; skipped live notification for device {}",
                device);
          }
        };
    if (TransactionSynchronizationManager.isActualTransactionActive()
        && TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              enqueue.run();
            }
          });
    } else {
      enqueue.run();
    }
  }

  /**
   * Publishes an empty retained payload, which removes the broker's retained message for this topic. Callers invoke
   * it after their transaction commits (for example after an ownership transfer); it enqueues immediately.
   */
  public void clearRetained(UUID device, String kind) {
    if (!properties.mqtt().enabled() || client.isEmpty()) return;
    MqttMessage empty = new MqttMessage(new byte[0]);
    empty.setQos(1);
    empty.setRetained(true);
    try {
      worker.execute(
          () -> {
            try {
              client.get().publish(properties.mqtt().topicPrefix() + "/" + device + "/" + kind, empty);
            } catch (Exception ex) {
              log.warn("Retained MQTT message could not be cleared for device {}: {}", device, ex.getMessage());
            }
          });
    } catch (RejectedExecutionException ex) {
      log.warn("MQTT notification queue unavailable; retained message not cleared for device {}", device);
    }
  }

  @PreDestroy
  public void close() {
    worker.shutdownNow();
  }
}
