package com.trackpro;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.rules.*;
import com.trackpro.scorecard.DriverScoreService;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.*;
import com.trackpro.config.TelemetryProperties;
import com.trackpro.controller.TelemetryController;
import com.trackpro.exception.GlobalExceptionHandler;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.TrackProUserPrincipal;
import com.trackpro.service.DashcamService;
import com.trackpro.telemetry.*;
import com.trackpro.trip.TripDetectionService;
import java.time.Instant;
import java.util.*;
import org.eclipse.paho.client.mqttv3.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real ingestion, alert rules, H2 persistence and REST; external transports are mocked. */
@DataJpaTest(properties={"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop"})
@ActiveProfiles("test")
class HardwareAlertsFlowTest {
 @Autowired DeviceRepository devices;
 @Autowired FuelReadingRepository fuels;
 @Autowired UserRepository users;
 @Autowired TelemetryEventRepository telemetry;
 @Autowired DeviceAlertRepository alerts;
 @Autowired TelemetryAlertJobRepository alertJobs;
 IMqttMessageListener inbound;
 SimpMessagingTemplate websocket;
 AlertService alertService;
 DeviceEntity gateway;
 MockMvc mvc;
 @Autowired javax.sql.DataSource testDataSource;
 @Autowired org.springframework.transaction.PlatformTransactionManager testManager;
 com.trackpro.telemetry.TelemetryAlertJobs jobs;
 @BeforeEach void setup() throws Exception {
  var user=new UserEntity(); user.setEmail("hardware-"+java.util.UUID.randomUUID()+"@example.test"); user.setDisplayName("Hardware Test"); user.setPasswordHash("test-only"); user=users.saveAndFlush(user);
  var p=new TrackProUserPrincipal(user.getId(), user.getEmail(), "test-only", true, List.of("USER"));
  SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(p,null,p.getAuthorities()));
  gateway=device("90"+String.format("%013d",Math.floorMod(java.util.UUID.randomUUID().getMostSignificantBits(),10000000000000L)),"Gateway",user);
  var props=new TelemetryProperties(new TelemetryProperties.Tcp(0,0,false),new TelemetryProperties.Mqtt("","","","","trackpro/devices",false));
  websocket=mock(SimpMessagingTemplate.class); alertService=new AlertService(alerts,devices,websocket,props,new ObjectMapper(),Optional.empty(),mock(DriverScoreService.class));
  var context=mock(AlertRuleContext.class);
  var evaluator=new AlertRuleEvaluator(List.of(new PowerHardwareRule(),new SecurityTheftRule()),context,alertService,telemetry,null);
  jobs=new com.trackpro.telemetry.TelemetryAlertJobs(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(testDataSource),telemetry,evaluator,testManager);
  var service=new TelemetryService(devices,telemetry,fuels,websocket,props,new ObjectMapper(),Optional.empty(),Optional.empty(),evaluator,alertService,Optional.empty(),mock(TripDetectionService.class),mock(com.trackpro.telemetry.TelemetryIngestGuard.class));org.springframework.test.util.ReflectionTestUtils.setField(service,"alertJobs",alertJobs);
  org.springframework.test.util.ReflectionTestUtils.setField(service,"gpsQuality",new GpsQualityPolicy(new org.springframework.jdbc.core.JdbcTemplate(testDataSource)));
  var broker=mock(IMqttClient.class);
  new MqttInboundListener(broker,service,props,new ObjectMapper(),mock(DashcamService.class)).subscribeOnStartup();
  var capture=ArgumentCaptor.forClass(IMqttMessageListener.class); verify(broker).subscribe(eq("trackpro/ingress/+/gps"),eq(1),capture.capture()); inbound=capture.getValue();
  mvc=MockMvcBuilders.standaloneSetup(new TelemetryController(telemetry,fuels,alerts,devices,users,service,mock(com.trackpro.licensing.DeviceLicenceGate.class),mock(com.trackpro.service.DeviceDirectoryService.class))).setControllerAdvice(new GlobalExceptionHandler()).build();
 }
 DeviceEntity device(String imei,String name,UserEntity user) { var d=new DeviceEntity(); d.setImei(imei); d.setName(name); d.setOwner(user); return devices.saveAndFlush(d); }
 void packet(String imei,String json) throws Exception { inbound.messageArrived("trackpro/ingress/"+imei+"/gps",new MqttMessage(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)));telemetry.flush();org.springframework.test.context.transaction.TestTransaction.flagForCommit();org.springframework.test.context.transaction.TestTransaction.end();jobs.drain();org.springframework.test.context.transaction.TestTransaction.start(); }
 @AfterEach void cleanup() { SecurityContextHolder.clearContext(); }
 @Test void mqttHardwareEventsPersistBroadcastReadAndAcknowledge() throws Exception {
  packet(gateway.getImei(),"{\"sats\":2,\"gps_fix\":true,\"external_power_connected\":false}");
  var saved=alerts.findByDeviceIdOrderByAlertTimeDesc(gateway.getId(),org.springframework.data.domain.Pageable.unpaged()).getContent();
  assertThat(saved).extracting(DeviceAlert::getAlertType).containsExactlyInAnyOrder(AlertType.LOW_GPS_SIGNAL,AlertType.POWER_CUT);
  mvc.perform(get("/api/v1/telemetry/alerts").param("deviceId",gateway.getId().toString())).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
  for (var alert:saved) {
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/telemetry/alerts/"+alert.getId()+"/acknowledge")).andExpect(status().isOk());
  }
  mvc.perform(get("/api/v1/telemetry/alerts").param("deviceId",gateway.getId().toString()).param("unacknowledgedOnly","true")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
  verify(websocket,times(2)).convertAndSend(eq("/topic/alerts"),any(Object.class));
 }
 @Test void lateAlarmRecordStillRaisesItsAlarmButNoPositionAlerts() throws Exception {
  var now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
  packet(gateway.getImei(),"{\"ts\":\""+now+"\",\"lat\":6.5,\"lon\":3.4,\"sats\":9,\"gps_fix\":true,\"ign\":true}");
  // Arrives after the newer fix: historical. It still raises SOS once; its low satellite count raises nothing.
  packet(gateway.getImei(),"{\"ts\":\""+now.minusSeconds(600)+"\",\"lat\":6.4,\"lon\":3.3,\"sats\":2,\"gps_fix\":true,\"alarm\":\"sos\"}");
  var saved=alerts.findByDeviceIdOrderByAlertTimeDesc(gateway.getId(),org.springframework.data.domain.Pageable.unpaged()).getContent();
  assertThat(saved).extracting(DeviceAlert::getAlertType).containsExactly(AlertType.SOS);
 }
 @Test void missingTelemetryDoesNotCreateHardwareAlerts() throws Exception {
  packet(gateway.getImei(),"{\"ign\":false,\"sats\":null,\"power_cut\":false}");
  assertThat(alerts.findByDeviceIdOrderByAlertTimeDesc(gateway.getId(),org.springframework.data.domain.Pageable.unpaged())).isEmpty();
 }
}
