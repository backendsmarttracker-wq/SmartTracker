package com.trackpro.mettax;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trackpro.exception.BadRequestException;
import com.trackpro.service.DashcamService;
import java.time.*;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class MettaCommandService {
  private final DashcamService dashcams;
  private final MettaConnections connections;
  private final MettaCommandRepository repository;
  private final ObjectMapper json;
  private final MettaFiles files;

  public MettaCommandService(
      DashcamService dashcams,
      MettaConnections connections,
      MettaCommandRepository repository,
      ObjectMapper json,
      MettaFiles files) {
    this.dashcams = dashcams;
    this.connections = connections;
    this.repository = repository;
    this.json = json;
    this.files = files;
  }

  @org.springframework.beans.factory.annotation.Autowired
  private com.trackpro.service.DeviceDirectoryService directory;

  @org.springframework.beans.factory.annotation.Autowired
  private com.trackpro.service.DeviceCommandLedger ledger;

  @org.springframework.beans.factory.annotation.Autowired
  private com.trackpro.service.CommandDispatchGuard guard;

  @org.springframework.beans.factory.annotation.Autowired
  private org.springframework.jdbc.core.JdbcTemplate jdbc;

  public MettaCommandLog send(UUID id, String key, JsonNode args) {
    return send(id, key, args, null);
  }

  public void requireManagement(UUID id) {
    directory.require(id, com.trackpro.security.PlatformCapability.DEVICE_MANAGE);
  }

  public MettaCommandLog send(UUID id, String key, JsonNode args, String idempotencyKey) {
    if (key == null || key.isBlank()) throw new BadRequestException("Choose a camera command");
    var device = dashcams.requireLicensedDashcam(id);
    directory.require(id, com.trackpro.security.PlatformCapability.DEVICE_MANAGE);
    if (Set.of("live", "liveControl", "playback", "playbackControl", "attachments", "upload", "uploadControl").contains(key)
        && jdbc.queryForObject("SELECT count(*) FROM video_recorders WHERE device_id=?", Integer.class, id) > 0)
      throw new BadRequestException("Use the managed video viewing and playback controls");
    if ("transparent".equals(key)
        && com.trackpro.security.CurrentUser.principal().roles().stream()
            .noneMatch(Set.of("SUPER_ADMIN", "ADMIN", "TENANT_ADMIN", "PLATFORM_ADMIN")::contains))
      throw new org.springframework.security.access.AccessDeniedException("Administrator access required");
    if ("relay".equals(key)) return relay(device, args, idempotencyKey);
    return issue(id, key, args);
  }

  /**
   * Vehicle relay/circuit control shares the engine-control submission ledger: a client key is mandatory, a retried
   * key returns the stored outcome before the motion interlock runs, and the device row is re-verified under lock
   * immediately before the camera dispatch.
   */
  private MettaCommandLog relay(
      com.trackpro.model.DeviceEntity device, JsonNode args, String idempotencyKey) {
    UUID requestKey = com.trackpro.service.IdempotencyKeys.require(idempotencyKey);
    UUID id = device.getId();
    directory.require(id, com.trackpro.security.PlatformCapability.DEVICE_MANAGE);
    if (args == null || !args.isObject())
      throw new BadRequestException("Command arguments must be an object");
    try {
      MettaCommands.encode("relay", args.deepCopy());
    } catch (IllegalArgumentException | IllegalStateException e) {
      throw new BadRequestException(e.getMessage());
    }
    String action = "CAMERA_RELAY_" + args.path("command").asInt();
    UUID actor = com.trackpro.security.CurrentUser.userId();
    var previous = ledger.existing(requestKey, actor, id, action);
    if (previous != null) return replay(id, previous);
    if (!connections.online(id))
      throw new BadRequestException(
          "Connect this camera to the MettaX control port to use advanced features");
    // Preserve the same motion interlock as normal asset controls.
    dashcams.requireStationaryForRelay(id);
    var claim = ledger.begin(requestKey, actor, id, action);
    if (!claim.created()) return replay(id, claim);
    var authorised =
        new com.trackpro.service.CommandDispatchGuard.Authorised(
            id,
            device.getOrganisation() == null ? null : device.getOrganisation().getId(),
            null,
            null,
            com.trackpro.security.PlatformCapability.DEVICE_MANAGE);
    final MettaCommandLog log;
    try {
      log = guard.dispatch(requestKey, authorised, () -> issue(id, "relay", args));
    } catch (com.trackpro.service.CommandDispatchGuard.Rejected rejected) {
      throw rejected;
    } catch (BadRequestException notSent) {
      ledger.finish(requestKey, "FAILED", null);
      throw notSent;
    } catch (RuntimeException uncertain) {
      ledger.finish(requestKey, "UNCONFIRMED", null);
      throw new BadRequestException(
          "Relay command submission is unconfirmed. Verify its outcome before sending another command.");
    }
    ledger.finish(requestKey, "SENT", log.id.toString());
    return log;
  }

  private MettaCommandLog replay(UUID device, com.trackpro.service.DeviceCommandLedger.Claim claim) {
    try {
      if (!claim.messageId().isBlank()) {
        var stored = repository.findById(UUID.fromString(claim.messageId()));
        if (stored.isPresent() && stored.get().deviceId.equals(device)) return stored.get();
      }
    } catch (IllegalArgumentException ignored) {
      // Fall through to the ledger outcome.
    }
    MettaCommandLog outcome = new MettaCommandLog();
    outcome.deviceId = device;
    outcome.command = "relay";
    outcome.status = claim.status();
    outcome.response = "Existing command submission; do not resend while its outcome is unconfirmed";
    return outcome;
  }

  @org.springframework.beans.factory.annotation.Value(
      "${TRACKPRO_SERVER_HOST:api.smarttracker.cloud}")
  private String attachmentHost;

  @org.springframework.beans.factory.annotation.Value("${trackpro.mettax.attachment-port:5017}")
  private int attachmentPort;

  public void requestAttachments(UUID id, String identifier) {
    if (!connections.online(id) || attachmentHost == null || attachmentHost.isBlank()) return;
    ObjectNode args =
        json.createObjectNode()
            .put("host", attachmentHost)
            .put("tcpPort", attachmentPort)
            .put("udpPort", 0)
            .put("identifierHex", identifier)
            .put("alertNumber", "");
    issue(id, "attachments", args);
  }

  @org.springframework.beans.factory.annotation.Autowired
  private org.springframework.beans.factory.ObjectProvider<MettaMediaServer> media;

  private MettaCommandLog issue(UUID id, String key, JsonNode args) {
    if (!connections.online(id))
      throw new BadRequestException(
          "Connect this camera to the MettaX control port to use advanced features");
    if (args == null || !args.isObject())
      throw new BadRequestException("Command arguments must be an object");
    ObjectNode arguments = args.deepCopy();
    if ("attachments".equals(key) && arguments.path("alertNumber").asText().isBlank())
      arguments.put("alertNumber", UUID.randomUUID().toString().replace("-", ""));
    final MettaCommands.Encoded encoded;
    try {
      MettaCommands.encode(key, arguments); // Validate before opening a media lease.
      if ("live".equals(key)
          && Set.of("2", "4").contains(arguments.path("mediaType").asText())
          && arguments.path("host").asText().equals(attachmentHost)) {
        var server = media.getIfAvailable();
        if (server == null) throw new IllegalArgumentException("MettaX voice service is disabled");
        int leased = server.reserve(id, arguments.path("channel").asInt(1));
        arguments.put("tcpPort", leased).put("udpPort", 0);
      }
      encoded = MettaCommands.encode(key, arguments);
    } catch (IllegalArgumentException | IllegalStateException e) {
      throw new BadRequestException(e.getMessage());
    }
    int sequence = connections.sequence(id);
    MettaCommandLog log = new MettaCommandLog();
    log.deviceId = id;
    log.command = key;
    log.messageId = encoded.messageId();
    log.sequence = sequence;
    log.status = "SENT";
    ObjectNode safe = arguments.deepCopy();
    safe.remove("password");
    if ("transparent".equals(key)) safe.put("dataHex", "[masked]");
    log.arguments = safe.toString();
    repository.saveAndFlush(log);
    if ("transparent".equals(key))
      jdbc.update(
          "INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,'VIDEO_PASSTHROUGH',?,?,CURRENT_TIMESTAMP,?)",
          UUID.randomUUID(), com.trackpro.security.CurrentUser.userId(), id,
          json.createObjectNode().put("commandId", log.id.toString()).toString());
    if (key.equals("attachments")) {
      try {
        files.authorize(
            id, arguments.path("alertNumber").asText(), arguments.path("identifierHex").asText());
      } catch (IllegalArgumentException | IllegalStateException e) {
        fail(log.id, e.getMessage());
        throw new BadRequestException(e.getMessage());
      }
    }
    try {
      connections
          .send(id, encoded.messageId(), sequence, encoded.body())
          .whenComplete(
              (v, error) -> {
                if (error != null) fail(log.id, "Camera disconnected before command delivery");
              });
    } catch (IllegalStateException e) {
      fail(log.id, e.getMessage());
      throw new BadRequestException(e.getMessage());
    }
    if ("liveControl".equals(key)
        && Set.of("0", "4").contains(arguments.path("control").asText())) {
      var server = media.getIfAvailable();
      if (server != null) server.release(id, arguments.path("channel").asInt(1));
    }
    return log;
  }

  public Page<MettaCommandLog> history(UUID id, Pageable pageable) {
    dashcams.requireAccessibleDashcam(id);
    return repository.findByDeviceIdOrderByCreatedAtDesc(id, pageable);
  }

  public void response(UUID id, MettaReports.Report report) {
    Object sequence = report.data().get("responseSequence");
    if (!(sequence instanceof Number n)) return;
    for (var log :
        repository.findByDeviceIdAndSequenceAndStatusIn(
            id, n.intValue(), List.of("SENT", "ACCEPTED"))) {
      Object responseId = report.data().get("responseMessageId");
      if (responseId instanceof Number message && message.intValue() != log.messageId) continue;
      int result = report.data().get("result") instanceof Number value ? value.intValue() : 0;
      log.status =
          result != 0
              ? "REJECTED"
              : report.kind().equals("COMMAND_RESULT")
                      && (log.command.equals("recordings")
                          || log.command.equals("capture")
                          || log.command.equals("upload"))
                  ? "ACCEPTED"
                  : "COMPLETED";
      log.response = json.valueToTree(report.data()).toString();
      log.updatedAt = Instant.now();
      repository.save(log);
    }
  }

  private void fail(UUID id, String message) {
    repository
        .findById(id)
        .ifPresent(
            log -> {
              if (log.status.equals("SENT")) {
                log.status = "FAILED";
                log.response = message;
                log.updatedAt = Instant.now();
                repository.save(log);
              }
            });
  }

  @Scheduled(fixedDelay = 30000)
  public void expire() {
    for (var log :
        repository.findByStatusInAndCreatedAtBefore(
            List.of("SENT", "ACCEPTED"), Instant.now().minusSeconds(300))) {
      log.status = "NO_RESPONSE";
      log.updatedAt = Instant.now();
      repository.save(log);
    }
  }
}
