package com.trackpro.mettax;

import static com.trackpro.mettax.MettaCodec.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Bounded, device-scoped attachment receiver with range tracking and retransmission support. */
@Service
public class MettaFiles {
  public record Grant(UUID deviceId, String identifier, Instant expires) {}

  /**
   * {@code capturedAtEpochMs} is when this server began receiving the file (epoch milliseconds, kept numeric so any
   * mapper configuration can round-trip it); null only for files stored before it was recorded.
   */
  public record Stored(UUID id, String name, long size, Long capturedAtEpochMs,Integer type) {
    public Stored(UUID id,String name,long size,Long capturedAtEpochMs){this(id,name,size,capturedAtEpochMs,null);}
  }

  public static final class Upload {
    public final UUID deviceId, id = UUID.randomUUID();
    public final String name;
    public final int type;
    public final long size;
    final Instant started = Instant.now();
    private final Path part;
    private final TreeMap<Long, Long> ranges = new TreeMap<>();
    private Instant touched = Instant.now();

    private Upload(UUID deviceId, String name, int type, long size, Path path) {
      this.deviceId = deviceId;
      this.name = name;
      this.type = type;
      this.size = size;
      this.part = path;
    }
  }

  private final Path root;
  private final ObjectMapper json;
  private final ConcurrentMap<String, Grant> grants = new ConcurrentHashMap<>();
  private final Set<Upload> uploads = ConcurrentHashMap.newKeySet();
  @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.video.VideoMediaCatalogue catalogue;
  @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.video.VideoLocalFiles mediaFiles;
  private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(MettaFiles.class);

  public MettaFiles(
      @Value("${trackpro.mettax.upload-directory:./uploads/mettax}") String directory,
      ObjectMapper json) {
    this.root = Path.of(directory).toAbsolutePath().normalize();
    this.json = json;
  }

  public void authorize(UUID id, String number, String identifier) {
    if (grants.size() > 1000) throw new IllegalStateException("Too many attachment transfers");
    if (grants.putIfAbsent(number, new Grant(id, identifier, Instant.now().plusSeconds(1800)))
        != null) throw new IllegalArgumentException("Attachment alert number must be unique");
  }

  public UUID attachmentDevice(Map<String, Object> report) {
    Grant g = grants.get(String.valueOf(report.get("alertNumber")));
    if (g == null
        || g.expires().isBefore(Instant.now())
        || !g.identifier().equalsIgnoreCase(String.valueOf(report.get("identifierHex"))))
      throw new IllegalArgumentException("Unrequested attachment upload");
    return g.deviceId();
  }

  public synchronized Upload begin(UUID id, String name, int type, long size) throws IOException {
    if (type < 0
        || type > 4
        || size < 0
        || size > 100L * 1024 * 1024
        || uploads.size() >= 128
        || uploads.stream().filter(u -> u.deviceId.equals(id)).count() >= 8)
      throw new IllegalArgumentException("Attachment size/count exceeds receiver limits");
    if (name.isBlank()
        || name.getBytes(GBK).length > 50
        || name.indexOf('\0') >= 0
        || name.contains("/")
        || name.contains("\\")) throw new IllegalArgumentException("Invalid attachment name");
    Path dir = root.resolve(id.toString());
    Files.createDirectories(dir);
    Path part = Files.createTempFile(dir, "transfer-", ".part");
    Upload u = new Upload(id, name, type, size, part);
    uploads.add(u);
    return u;
  }

  public void chunk(Upload u, String name, long offset, byte[] data) throws IOException {
    if (u == null
        || !uploads.contains(u)
        || !u.name.equals(name)
        || offset < 0
        || data.length > 65536
        || offset + data.length > u.size)
      throw new IllegalArgumentException("Unexpected attachment data");
    synchronized (u) {
      if (!uploads.contains(u)) throw new IllegalArgumentException("Attachment transfer expired");
      try (RandomAccessFile file = new RandomAccessFile(u.part.toFile(), "rw")) {
        file.seek(offset);
        file.write(data);
      }
      long start = offset, end = offset + data.length;
      var lower = u.ranges.floorEntry(start);
      if (lower != null && lower.getValue() >= start) {
        start = lower.getKey();
        end = Math.max(end, lower.getValue());
        u.ranges.remove(lower.getKey());
      }
      var next = u.ranges.ceilingEntry(start);
      while (next != null && next.getKey() <= end) {
        end = Math.max(end, next.getValue());
        u.ranges.remove(next.getKey());
        next = u.ranges.ceilingEntry(start);
      }
      u.ranges.put(start, end);
      u.touched = Instant.now();
    }
  }

  public byte[] completion(Upload u, String name, int type, long size) throws IOException {
    if (u == null || !u.name.equals(name) || u.type != type || u.size != size)
      throw new IllegalArgumentException("Unexpected upload completion");
    synchronized (u) {
      if(!uploads.contains(u)){
        if(Files.isRegularFile(root.resolve(u.deviceId.toString()).resolve(u.id+".json")))return new Writer().string8(name).u8(type).u8(0).u8(0).array();
        throw new IllegalArgumentException("Attachment transfer is no longer active");
      }
      List<long[]> gaps = new ArrayList<>();
      long cursor = 0;
      for (var range : u.ranges.entrySet()) {
        if (range.getKey() > cursor) gaps.add(new long[] {cursor, range.getKey() - cursor});
        cursor = Math.max(cursor, range.getValue());
      }
      if (cursor < size) gaps.add(new long[] {cursor, size - cursor});
      Writer w =
          new Writer()
              .string8(name)
              .u8(type)
              .u8(gaps.isEmpty() ? 0 : 1)
              .u8(Math.min(gaps.size(), 255));
      for (int i = 0; i < Math.min(gaps.size(), 255); i++)
        w.u32(gaps.get(i)[0]).u32(gaps.get(i)[1]);
      if (gaps.isEmpty()) {
        Path metadata=root.resolve(u.deviceId.toString()).resolve(u.id+".json"),temporary=metadata.resolveSibling(u.id+".json.part");
        json.writeValue(temporary.toFile(),new Stored(u.id,name,size,u.started.toEpochMilli(),type));
        Files.move(temporary,metadata,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        Files.move(u.part,root.resolve(u.deviceId.toString()).resolve(u.id+".data"),StandardCopyOption.ATOMIC_MOVE);
        uploads.remove(u);
        if(catalogue!=null&&mediaFiles!=null)try{catalogue.stage(mediaFiles.read(u.deviceId,u.id));}
        catch(RuntimeException|IOException deferred){log.warn("Video catalogue enqueue deferred ({})",deferred.getClass().getSimpleName());}
      }
      return w.array();
    }
  }

  public void abandon(Upload u) {
    synchronized (u) {
      try {
        Files.deleteIfExists(u.part);
      } catch (IOException ignored) {
      }
      uploads.remove(u);
    }
  }

  public boolean completed(Upload u) {
    return !uploads.contains(u);
  }

  public Stored store(UUID device, byte[] bytes, String name, int type) throws IOException {
    Upload u = begin(device, name, type, bytes.length);
    for (int offset = 0; offset < bytes.length; offset += 65536)
      chunk(
          u,
          name,
          offset,
          Arrays.copyOfRange(bytes, offset, Math.min(bytes.length, offset + 65536)));
    completion(u, name, type, bytes.length);
    return new Stored(u.id, name, u.size, u.started.toEpochMilli(),type);
  }

  public Path path(UUID device, UUID file) {
    return root.resolve(device.toString()).resolve(file + ".data");
  }

  public Stored metadata(UUID device, UUID file) throws IOException {
    return json.readValue(
        root.resolve(device.toString()).resolve(file + ".json").toFile(), Stored.class);
  }

  /**
   * Metadata for a file that the device's current account may see: files received before the device's ownership
   * boundary are reported as missing.
   */
  public Stored visibleMetadata(UUID device, UUID file, Instant visibleFrom) throws IOException {
    Stored stored = metadata(device, file);
    if (visibleFrom == null) return stored;
    Instant captured =
        stored.capturedAtEpochMs() == null ? null : Instant.ofEpochMilli(stored.capturedAtEpochMs());
    if (captured == null)
      captured =
          Files.getLastModifiedTime(root.resolve(device.toString()).resolve(file + ".json"))
              .toInstant();
    if (captured.isBefore(visibleFrom)) throw new NoSuchFileException("Camera file not found");
    return stored;
  }

  /** Ownership transfer: outstanding upload grants and partial uploads for the device are discarded. */
  public void revoke(UUID device) {
    grants.entrySet().removeIf(e -> e.getValue().deviceId().equals(device));
    for (Upload u : uploads) if (u.deviceId.equals(device)) abandon(u);
  }

  @Scheduled(fixedDelay = 60000)
  public void expire() {
    Instant cutoff = Instant.now().minusSeconds(1800);
    grants.entrySet().removeIf(e -> e.getValue().expires().isBefore(Instant.now()));
    for (Upload u : uploads)
      if (u.touched.isBefore(cutoff)) {
        synchronized (u) {
          try {
            Files.deleteIfExists(u.part);
          } catch (IOException ignored) {
          }
          uploads.remove(u);
        }
      }
  }
}
