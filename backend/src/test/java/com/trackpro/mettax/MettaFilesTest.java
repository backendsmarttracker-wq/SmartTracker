package com.trackpro.mettax;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MettaFilesTest {
  @TempDir Path directory;

  @Test
  void missingRangesAreRequestedBeforePublishingFiles() throws Exception {
    var files = new MettaFiles(directory.toString(), new ObjectMapper());
    UUID id = UUID.randomUUID();
    var u = files.begin(id, "alert.mp4", 2, 8);
    files.chunk(u, "alert.mp4", 4, new byte[] {5, 6, 7, 8});
    byte[] response = files.completion(u, "alert.mp4", 2, 8);
    var r = new MettaCodec.Reader(response);
    assertThat(r.string8()).isEqualTo("alert.mp4");
    r.u8();
    assertThat(r.u8()).isEqualTo(1);
    assertThat(r.u8()).isEqualTo(1);
    assertThat(r.u32()).isZero();
    assertThat(r.u32()).isEqualTo(4);
    assertThat(Files.exists(files.path(id, u.id))).isFalse();
    files.chunk(u, "alert.mp4", 0, new byte[] {1, 2, 3, 4});
    files.completion(u, "alert.mp4", 2, 8);
    assertThat(Files.readAllBytes(files.path(id, u.id))).containsExactly(1, 2, 3, 4, 5, 6, 7, 8);
    assertThat(files.metadata(id, u.id).name()).isEqualTo("alert.mp4");
  }

  @Test
  void arbitraryPathsOffsetsAndUnrequestedTransfersAreRejected() throws Exception {
    var files = new MettaFiles(directory.toString(), new ObjectMapper());
    UUID id = UUID.randomUUID();
    assertThatThrownBy(() -> files.begin(id, "../secret", 0, 2))
        .isInstanceOf(IllegalArgumentException.class);
    var u = files.begin(id, "a.jpg", 0, 2);
    assertThatThrownBy(() -> files.chunk(u, "a.jpg", 2, new byte[] {1}))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> files.attachmentDevice(Map.of("alertNumber", "unknown", "identifierHex", "00")))
        .isInstanceOf(IllegalArgumentException.class);
    files.authorize(id, "known", "abcd");
    assertThat(files.attachmentDevice(Map.of("alertNumber", "known", "identifierHex", "abcd")))
        .isEqualTo(id);
    assertThatThrownBy(
            () -> files.attachmentDevice(Map.of("alertNumber", "known", "identifierHex", "ffff")))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
