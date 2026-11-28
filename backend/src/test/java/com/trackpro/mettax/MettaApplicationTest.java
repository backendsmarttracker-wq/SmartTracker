package com.trackpro.mettax;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.TrackProUserPrincipal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "spring.flyway.enabled=false",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.datasource.url=jdbc:h2:mem:mettaxcontext;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
      "trackpro.telemetry.tcp.enabled=false",
      "trackpro.telemetry.mqtt.enabled=false",
      "trackpro.dashcam.streaming.enabled=false",
      "trackpro.mettax.enabled=true",
      "trackpro.mettax.gateway-host=127.0.0.1",
      "trackpro.mettax.gateway-port=1",
      "trackpro.bootstrap.admin.enabled=false",
      "trackpro.ai.enabled=false",
      "trackpro.uploads.path=${java.io.tmpdir}/mettax-test-documents",
      "trackpro.mettax.upload-directory=${java.io.tmpdir}/mettax-test-files"
    })
@AutoConfigureMockMvc(print = org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@ActiveProfiles("test")
class MettaApplicationTest {
  private static int availablePort() {
    try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  private static final int CONTROL = availablePort(),
      ATTACHMENT = availablePort(),
      MEDIA = availablePort();

  @org.springframework.test.context.DynamicPropertySource
  static void ports(org.springframework.test.context.DynamicPropertyRegistry registry) {
    registry.add("trackpro.mettax.control-port", () -> CONTROL);
    registry.add("trackpro.mettax.attachment-port", () -> ATTACHMENT);
    registry.add("trackpro.mettax.media-port", () -> MEDIA);
  }

  @Autowired MockMvc mvc;
  @Autowired DeviceRepository devices;
  @Autowired UserRepository users;
  @Autowired RoleRepository roles;
  @Autowired OrganisationRepository accounts;
  @Autowired MettaConnections connections;
  @Autowired MettaCommandRepository commands;
  @Autowired MettaReportService reports;
  @org.springframework.test.context.bean.override.mockito.MockitoBean com.trackpro.video.VideoEventOperations videoEvents;
  @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
  @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
  @Autowired MettaFiles files;
  DeviceEntity camera;
  UsernamePasswordAuthenticationToken owner, other;

  private UsernamePasswordAuthenticationToken user(String email) {
    var u = new UserEntity();
    u.setEmail(email);
    u.setDisplayName("Camera Test");
    u.setPasswordHash("test-only");
    var account=new OrganisationEntity();account.setName("Camera fixture");account.setSlug("fixture-"+UUID.randomUUID());account.setAdminEmail(email);u.setOrganisation(accounts.saveAndFlush(account));
    u.getRoles().add(roles.findByName(RoleName.FLEET_MANAGER).orElseThrow());
    u = users.saveAndFlush(u);
    var p = new TrackProUserPrincipal(u.getId(), email, "test-only", true, List.of("FLEET_MANAGER"));
    return new UsernamePasswordAuthenticationToken(p, null, p.getAuthorities());
  }

  @BeforeEach
  void setup() {
    owner = user(UUID.randomUUID() + "@example.test");
    other = user(UUID.randomUUID() + "@example.test");
    camera = new DeviceEntity();
    camera.setImei("test-" + UUID.randomUUID().toString().substring(0, 12));
    camera.setSerialNo("105045133913");
    camera.setName("Metta Test");
    camera.setDeviceType("Dashcam");
    camera.setOwner(
        users.findById(((TrackProUserPrincipal) owner.getPrincipal()).userId()).orElseThrow());
    camera.setOrganisation(camera.getOwner().getOrganisation());
    camera = devices.saveAndFlush(camera);
  }

  @Test
  void ownerSeesCapabilitiesButOtherUsersCannotReadOrSend() throws Exception {
    String base = "/api/v1/dashcams/" + camera.getId() + "/mettax";
    mvc.perform(get(base + "/capabilities").with(authentication(owner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value("1.9.0.1"))
        .andExpect(jsonPath("$.commands.length()").value(13))
        .andExpect(jsonPath("$.connected").value(false));
    mvc.perform(get(base + "/commands").with(authentication(other)))
        .andExpect(status().isNotFound());
    mvc.perform(
            post(base + "/commands")
                .with(authentication(other))
                .contentType("application/json")
                .content("{\"command\":\"relay\",\"arguments\":{\"command\":112}}"))
        .andExpect(status().isNotFound());
    mvc.perform(get(base + "/files/" + UUID.randomUUID()).with(authentication(other)))
        .andExpect(status().isNotFound());
    mvc.perform(get(base + "/audio/1").with(authentication(other)))
        .andExpect(status().isNotFound());
    mvc.perform(get(base + "/capabilities")).andExpect(status().isUnauthorized());
  }

  @Test
  void disconnectedCameraDoesNotReportCommandSuccess() throws Exception {
    grantVideo();
    mvc.perform(
            post("/api/v1/dashcams/" + camera.getId() + "/mettax/commands")
                .with(authentication(owner))
                .contentType("application/json")
                .content("{\"command\":\"recordings\",\"arguments\":{}}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void commandHistoryWaitsForCameraResultsAndKeepsRejectedResults() throws Exception {
    grantVideo();
    var channel = new io.netty.channel.embedded.EmbeddedChannel();
    var session = new MettaConnections.Session(camera.getId(), "105045133913", -1, channel);
    connections.authenticated(session);
    try {
      String base = "/api/v1/dashcams/" + camera.getId() + "/mettax";
      var response =
          mvc.perform(
                  post(base + "/commands")
                      .with(authentication(owner))
                      .contentType("application/json")
                      .content("{\"command\":\"recordings\",\"arguments\":{}}"))
              .andExpect(status().isAccepted())
              .andExpect(jsonPath("$.status").value("SENT"))
              .andReturn();
      UUID id =
          UUID.fromString(
              json.readTree(response.getResponse().getContentAsString()).get("id").asText());
      var command = commands.findById(id).orElseThrow();
      reports.accept(
          camera.getId(),
          new MettaCodec.Message(
              0x0001,
              "105045133913",
              1,
              -1,
              1,
              1,
              new MettaCodec.Writer().u16(command.sequence).u16(0x9205).u8(0).array()));
      org.assertj.core.api.Assertions.assertThat(commands.findById(id).orElseThrow().status)
          .isEqualTo("ACCEPTED");
      reports.accept(
          camera.getId(),
          new MettaCodec.Message(
              0x1205,
              "105045133913",
              2,
              -1,
              1,
              1,
              new MettaCodec.Writer().u16(command.sequence).u32(0).array()));
      org.assertj.core.api.Assertions.assertThat(commands.findById(id).orElseThrow().status)
          .isEqualTo("COMPLETED");
      mvc.perform(
              post(base + "/commands")
                  .with(authentication(owner))
                  .contentType("application/json")
                  .content("{\"command\":\"relay\",\"arguments\":{\"command\":112}}"))
          .andExpect(status().isBadRequest());
    } finally {
      connections.disconnected(session);
      channel.runPendingTasks();
      channel.finishAndReleaseAll();
    }
  }

  @Test
  void relayNeedsAnIdempotencyKeyAndARetryReturnsTheStoredOutcomeBeforeTheInterlock()
      throws Exception {
    grantVideo();
    var channel = new io.netty.channel.embedded.EmbeddedChannel();
    var session = new MettaConnections.Session(camera.getId(), "105045133913", -1, channel);
    connections.authenticated(session);
    try {
      String base = "/api/v1/dashcams/" + camera.getId() + "/mettax/commands";
      String relay = "{\"command\":\"relay\",\"arguments\":{\"command\":112}}";
      mvc.perform(post(base).with(authentication(owner)).contentType("application/json").content(relay))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Idempotency-Key")));
      mvc.perform(
              post(base)
                  .with(authentication(owner))
                  .header("Idempotency-Key", "not-a-uuid")
                  .contentType("application/json")
                  .content(relay))
          .andExpect(status().isBadRequest());
      UUID key = UUID.randomUUID();
      // No stationary GPS fix: the interlock refuses and nothing is claimed.
      mvc.perform(
              post(base)
                  .with(authentication(owner))
                  .header("Idempotency-Key", key.toString())
                  .contentType("application/json")
                  .content(relay))
          .andExpect(status().isBadRequest());
      org.assertj.core.api.Assertions.assertThat(
              jdbc.queryForObject("SELECT count(*) FROM device_command_attempts", Integer.class))
          .isZero();
      UUID actor = ((TrackProUserPrincipal) owner.getPrincipal()).userId();
      jdbc.update(
          "INSERT INTO device_command_attempts(id,actor_id,device_id,action,status,created_at,updated_at) VALUES(?,?,?,'CAMERA_RELAY_112','SENT',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
          key,
          actor,
          camera.getId());
      long logged = commands.count();
      mvc.perform(
              post(base)
                  .with(authentication(owner))
                  .header("Idempotency-Key", key.toString())
                  .contentType("application/json")
                  .content(relay))
          .andExpect(status().isAccepted())
          .andExpect(jsonPath("$.status").value("SENT"));
      org.assertj.core.api.Assertions.assertThat(commands.count()).isEqualTo(logged);
      // The same key cannot be reused for the opposite relay state.
      mvc.perform(
              post(base)
                  .with(authentication(owner))
                  .header("Idempotency-Key", key.toString())
                  .contentType("application/json")
                  .content("{\"command\":\"relay\",\"arguments\":{\"command\":113}}"))
          .andExpect(status().isBadRequest());
    } finally {
      connections.disconnected(session);
      channel.runPendingTasks();
      channel.finishAndReleaseAll();
    }
  }

  @Test
  void transferredCameraHidesThePreviousOwnersCommandsAndFiles() throws Exception {
    String base = "/api/v1/dashcams/" + camera.getId() + "/mettax";
    var before = new MettaCommandLog();
    before.deviceId = camera.getId();
    before.command = "recordings";
    before.status = "COMPLETED";
    before.createdAt = java.time.Instant.now().minusSeconds(3600);
    before = commands.saveAndFlush(before);
    var file = files.store(camera.getId(), new byte[] {1, 2, 3}, "before.jpg", 0);
    mvc.perform(get(base + "/files/" + file.id()).with(authentication(owner)))
        .andExpect(status().isForbidden());
    grantVideo();
    mvc.perform(get(base + "/files/" + file.id()).with(authentication(owner)))
        .andExpect(status().isOk());
    camera.setDataVisibleFrom(java.time.Instant.now().plusSeconds(1));
    camera = devices.saveAndFlush(camera);
    Thread.sleep(1100);
    var after = new MettaCommandLog();
    after.deviceId = camera.getId();
    after.command = "recordings";
    after.status = "SENT";
    after = commands.saveAndFlush(after);
    mvc.perform(get(base + "/commands").with(authentication(owner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content.length()").value(1))
        .andExpect(jsonPath("$.content[0].id").value(after.id.toString()));
    mvc.perform(get(base + "/files/" + file.id()).with(authentication(owner)))
        .andExpect(status().isNotFound());
    mvc.perform(get(base + "/files/" + file.id() + "/telemetry").with(authentication(owner)))
        .andExpect(status().isNotFound());
  }

  private void grantVideo() {
    UUID pack=UUID.randomUUID();
    jdbc.update("INSERT INTO licence_packs(id,organisation_id,plan,duration_seconds,revoked,created_by,created_at) VALUES(?,?,'VIDEO_AI',86400,false,?,CURRENT_TIMESTAMP)",pack,camera.getOrganisation().getId(),((TrackProUserPrincipal)owner.getPrincipal()).userId());
    jdbc.update("INSERT INTO licence_slots(id,pack_id,mint_pack_id,device_id,remaining_seconds,expires_at,assigned_at) VALUES(?,?,?,?,0,?,CURRENT_TIMESTAMP)",UUID.randomUUID(),pack,pack,camera.getId(),java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(3600)));
  }

  @Test void nativeRecorderCannotBypassManagedViewingThroughOldCommandsOrMediaRoutes()throws Exception{
    grantVideo();jdbc.update("INSERT INTO video_recorders(device_id,organisation_id,terminal_id,auth_code_encrypted,credential_version,enrolment_until,next_sequence,created_at) VALUES(?,?,?,'test-only',1,CURRENT_TIMESTAMP,0,CURRENT_TIMESTAMP)",camera.getId(),camera.getOrganisation().getId(),camera.getSerialNo());
    mvc.perform(post("/api/v1/dashcams/"+camera.getId()+"/mettax/commands").with(authentication(owner)).contentType("application/json").content("{\"command\":\"live\",\"arguments\":{}}"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("managed")));
    mvc.perform(get("/api/v1/dashcams/"+camera.getId()+"/stream/1/live.m3u8").with(authentication(owner)))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("managed")));
  }

  @Test
  void unlicensedCameraCannotSendCommandsOrAccessAudioAndLicensedManagerCannotPassthrough() throws Exception {
    String base = "/api/v1/dashcams/" + camera.getId() + "/mettax";
    mvc.perform(post(base + "/commands").with(authentication(owner)).contentType("application/json")
        .content("{\"command\":\"recordings\",\"arguments\":{}}"))
        .andExpect(status().isForbidden());
    mvc.perform(get(base + "/audio/1").with(authentication(owner))).andExpect(status().isForbidden());
    mvc.perform(get(base + "/data/1").with(authentication(owner))).andExpect(status().isForbidden());
    mvc.perform(post(base + "/audio/1").with(authentication(owner)).contentType("application/octet-stream").content(new byte[]{0,0}))
        .andExpect(status().isForbidden());
    grantVideo();
    mvc.perform(post(base + "/commands").with(authentication(owner)).contentType("application/json")
        .content("{\"command\":\"transparent\",\"arguments\":{\"type\":0,\"dataHex\":\"0102\"}}"))
        .andExpect(status().isForbidden());
  }
}
