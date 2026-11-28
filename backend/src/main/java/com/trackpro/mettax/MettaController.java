package com.trackpro.mettax;

import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.exception.NotFoundException;
import com.trackpro.service.DashcamService;
import java.util.*;
import org.springframework.core.io.*;
import org.springframework.data.domain.*;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/dashcams/{deviceId}/mettax")
public class MettaController {
  private final MettaAudioBuffer audioBuffer;
  private final MettaCommandService commands;
  private final DashcamService dashcams;
  private final MettaConnections connections;
  private final MettaFiles files;
  private final org.springframework.beans.factory.ObjectProvider<MettaMediaServer> media;
  @org.springframework.beans.factory.annotation.Autowired private com.trackpro.video.VideoStorage videoStorage;
  @org.springframework.beans.factory.annotation.Autowired private com.trackpro.video.VideoMediaService videoMedia;
  @org.springframework.beans.factory.annotation.Autowired private com.trackpro.video.VideoMediaCatalogue videoCatalogue;

  public MettaController(
      MettaCommandService commands,
      DashcamService dashcams,
      MettaConnections connections,
      MettaFiles files,
      org.springframework.beans.factory.ObjectProvider<MettaMediaServer> media,
      MettaAudioBuffer audioBuffer) {
    this.commands = commands;
    this.dashcams = dashcams;
    this.connections = connections;
    this.files = files;
    this.media = media;
    this.audioBuffer = audioBuffer;
  }

  @org.springframework.beans.factory.annotation.Value(
      "${TRACKPRO_SERVER_HOST:api.smarttracker.cloud}")
  private String publicHost;

  @org.springframework.beans.factory.annotation.Value("${trackpro.mettax.media-port:5018}")
  private int mediaPort;

  @org.springframework.beans.factory.annotation.Value("${trackpro.mettax.attachment-port:5017}")
  private int attachmentPort;

  public record Request(String command, JsonNode arguments) {}

  @GetMapping("/capabilities")
  public Map<String, Object> capabilities(@PathVariable UUID deviceId) {
    dashcams.requireAccessibleDashcam(deviceId);
    return Map.of(
        "version",
        "1.9.0.1",
        "connected",
        connections.online(deviceId),
        "commands",
        MettaCommands.CATALOG,
        "serverDefaults",
        Map.of("host", publicHost, "mediaPort", mediaPort, "attachmentPort", attachmentPort),
        "notSpecified",
        List.of(
            "Passenger flow reporting (vendor TODO)",
            "Driver ID detection (vendor TODO)",
            "Temperature/humidity custom field scaling",
            "TPMS wheel count/list overlapping offsets require a vendor packet fixture"));
  }

  @GetMapping("/commands")
  public Page<MettaCommandLog> history(
      @PathVariable UUID deviceId, @PageableDefault(size = 20) Pageable pageable) {
    return commands.history(deviceId, pageable);
  }

  @PostMapping("/commands")
  public ResponseEntity<MettaCommandLog> send(
      @PathVariable UUID deviceId,
      @RequestBody Request request,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
    return ResponseEntity.accepted()
        .body(commands.send(deviceId, request.command(), request.arguments(), idempotencyKey));
  }

  @GetMapping("/audio/{channel}")
  public java.util.List<MettaAudioBuffer.Chunk> listen(
      @PathVariable UUID deviceId,
      @PathVariable int channel,
      @RequestParam(defaultValue = "0") long after) {
    dashcams.requireLicensedDashcam(deviceId);
    if (channel < 1 || channel > 37)
      throw new com.trackpro.exception.BadRequestException("Invalid camera channel");
    return audioBuffer.read(deviceId, channel, after);
  }

  @GetMapping("/data/{channel}")
  public List<MettaAudioBuffer.Chunk> data(
      @PathVariable UUID deviceId,
      @PathVariable int channel,
      @RequestParam(defaultValue = "0") long after) {
    dashcams.requireLicensedDashcam(deviceId);
    if (channel < 1 || channel > 37)
      throw new com.trackpro.exception.BadRequestException("Invalid camera channel");
    return audioBuffer.data(deviceId, channel, after);
  }

  @PostMapping(value = "/audio/{channel}", consumes = "application/octet-stream")
  public void audio(
      @PathVariable UUID deviceId, @PathVariable int channel, @RequestBody byte[] pcm) {
    dashcams.requireLicensedDashcam(deviceId);
    commands.requireManagement(deviceId);
    var server = media.getIfAvailable();
    if (server == null)
      throw new com.trackpro.exception.BadRequestException("MettaX media adapter is disabled");
    try {
      server.audio(deviceId, channel, pcm);
    } catch (IllegalArgumentException | IllegalStateException e) {
      throw new com.trackpro.exception.BadRequestException(e.getMessage());
    }
  }

  @GetMapping("/files/{fileId}/telemetry")
  public Map<String, Object> fileTelemetry(
      @PathVariable UUID deviceId,
      @PathVariable UUID fileId,
      @RequestParam(defaultValue = "0") int offset,
      @RequestParam(defaultValue = "100") int limit) {
    var device = dashcams.requireLicensedDashcam(deviceId);
    if (offset < 0 || limit < 1 || limit > 100)
      throw new com.trackpro.exception.BadRequestException("Invalid telemetry page");
    try {
      var metadata = files.visibleMetadata(deviceId, fileId, device.getDataVisibleFrom(),device.getOrganisation()==null?null:device.getOrganisation().getId());
      if (metadata.size() == 0 || metadata.size() % 64 != 0)
        throw new com.trackpro.exception.BadRequestException(
            "This file does not contain 64-byte telemetry records");
      List<Object> rows = new ArrayList<>();
      if(videoStorage!=null&&videoStorage.required()){
        byte[] data=videoMedia.telemetry(deviceId,fileId,offset,limit);
        for(int i=0;i+64<=data.length;i+=64)rows.add(MettaReports.attachmentTelemetry(java.util.Arrays.copyOfRange(data,i,i+64)));
      }else try (var input = new java.io.RandomAccessFile(files.path(deviceId, fileId).toFile(), "r")) {
        input.seek((long) offset * 64);
        for (int i = 0; i < limit && input.getFilePointer() < input.length(); i++) {
          byte[] record = new byte[64];
          input.readFully(record);
          rows.add(MettaReports.attachmentTelemetry(record));
        }
      }
      return Map.of("total", metadata.size() / 64, "offset", offset, "records", rows);
    } catch (java.io.IOException e) {
      throw new NotFoundException("Camera telemetry file not found");
    } catch (IllegalArgumentException e) {
      throw new com.trackpro.exception.BadRequestException(e.getMessage());
    }
  }

  @GetMapping("/files/{fileId}")
  public ResponseEntity<Resource> file(@PathVariable UUID deviceId, @PathVariable UUID fileId) {
    var device = dashcams.requireLicensedDashcam(deviceId);
    try {
      var metadata = files.visibleMetadata(deviceId, fileId, device.getDataVisibleFrom(),device.getOrganisation()==null?null:device.getOrganisation().getId());
      if(videoStorage!=null&&videoStorage.required()){
        var row=videoCatalogue.find(fileId).orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Video evidence is awaiting cloud storage"));
        if(!row.device().equals(deviceId))throw new NotFoundException("Camera file not found");
        return ResponseEntity.status(HttpStatus.FOUND).header("Cache-Control","private, no-store").location(java.net.URI.create(videoMedia.link(fileId).url())).build();
      }
      Resource resource = new FileSystemResource(files.path(deviceId, fileId));
      if (!resource.exists()) throw new NotFoundException("Camera file not found");
      return ResponseEntity.ok()
          .contentType(MediaType.APPLICATION_OCTET_STREAM)
          .contentLength(metadata.size())
          .header("X-Content-Type-Options", "nosniff")
          .header(
              HttpHeaders.CONTENT_DISPOSITION,
              ContentDisposition.attachment()
                  .filename(metadata.name(), java.nio.charset.StandardCharsets.UTF_8)
                  .build()
                  .toString())
          .body(resource);
    } catch (java.io.IOException e) {
      throw new NotFoundException("Camera file not found");
    }
  }
}
