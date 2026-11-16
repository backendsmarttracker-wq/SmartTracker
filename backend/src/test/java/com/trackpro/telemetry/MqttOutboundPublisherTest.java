package com.trackpro.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.config.TelemetryProperties;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.eclipse.paho.client.mqttv3.IMqttClient;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.junit.jupiter.api.*;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class MqttOutboundPublisherTest {
  IMqttClient client;
  MqttOutboundPublisher publisher;

  @BeforeEach
  void setup() {
    client = mock(IMqttClient.class);
    publisher =
        new MqttOutboundPublisher(
            Optional.of(client),
            new TelemetryProperties(
                new TelemetryProperties.Tcp(0, 0, false),
                new TelemetryProperties.Mqtt("", "", "", "", "trackpro/devices", true)),
            new ObjectMapper());
  }

  @AfterEach
  void cleanup() {
    publisher.close();
    if (TransactionSynchronizationManager.isSynchronizationActive())
      TransactionSynchronizationManager.clearSynchronization();
    TransactionSynchronizationManager.setActualTransactionActive(false);
  }

  void begin() {
    TransactionSynchronizationManager.initSynchronization();
    TransactionSynchronizationManager.setActualTransactionActive(true);
  }

  @Test
  void onlyCommittedDataIsPublishedOnAnIndependentThread() throws Exception {
    begin();
    CountDownLatch delivered = new CountDownLatch(1);
    doAnswer(
            call -> {
              assertThat(Thread.currentThread().getName()).isEqualTo("mqtt-outbound");
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              MqttMessage message = call.getArgument(1);
              assertThat(message.isRetained()).isTrue();
              assertThat(message.getQos()).isEqualTo(1);
              delivered.countDown();
              return null;
            })
        .when(client)
        .publish(anyString(), any(MqttMessage.class));
    UUID device = UUID.randomUUID();
    publisher.publish(device, "telemetry", Map.of("speed", 22));
    verifyNoInteractions(client);
    TransactionSynchronizationManager.getSynchronizations()
        .forEach(TransactionSynchronization::afterCommit);
    assertThat(delivered.await(3, TimeUnit.SECONDS)).isTrue();
    verify(client).publish(eq("trackpro/devices/" + device + "/telemetry"), any(MqttMessage.class));
  }

  @Test
  void rollbackNeverPublishes() {
    begin();
    publisher.publish(UUID.randomUUID(), "alert", Map.of("message", "test"));
    TransactionSynchronizationManager.getSynchronizations()
        .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
    verifyNoInteractions(client);
  }

  @Test
  void blockedBrokerDoesNotBlockTheSubmittingThread() throws Exception {
    CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
    doAnswer(
            call -> {
              entered.countDown();
              release.await(3, TimeUnit.SECONDS);
              return null;
            })
        .when(client)
        .publish(anyString(), any(MqttMessage.class));
    assertTimeoutPreemptively(
        java.time.Duration.ofSeconds(2),
        () -> publisher.publish(UUID.randomUUID(), "alert", Map.of("message", "test")));
    assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
    publisher.publish(UUID.randomUUID(), "fuel", Map.of("litres", 42));
    release.countDown();
  }

  @Test
  void transferClearsTheRetainedTelemetryWithAnEmptyRetainedMessage() throws Exception {
    CountDownLatch delivered = new CountDownLatch(1);
    UUID device = UUID.randomUUID();
    doAnswer(
            call -> {
              MqttMessage message = call.getArgument(1);
              assertThat(message.isRetained()).isTrue();
              assertThat(message.getPayload()).isEmpty();
              delivered.countDown();
              return null;
            })
        .when(client)
        .publish(eq("trackpro/devices/" + device + "/telemetry"), any(MqttMessage.class));
    publisher.clearRetained(device, "telemetry");
    assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
  }
}
