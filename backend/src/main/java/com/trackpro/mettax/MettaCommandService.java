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

  public MettaCommandLog send(UUID id, String key, JsonNode args) {
    dashcams.requireAccessibleDashcam(id);
    return issue(id, key, args);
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
    if (key.equals("relay")) {
      // Preserve the same motion interlock as normal asset controls.
      dashcams.requireStationaryForRelay(id);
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
    log.arguments = safe.toString();
    repository.saveAndFlush(log);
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
