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
            () -> files.attachmentDevice(Map.<String, Object>of("alertNumber", "unknown", "identifierHex", "00")))
        .isInstanceOf(IllegalArgumentException.class);
    files.authorize(id, "known", "abcd");
    assertThat(files.attachmentDevice(Map.<String, Object>of("alertNumber", "known", "identifierHex", "abcd")))
        .isEqualTo(id);
    assertThatThrownBy(
            () -> files.attachmentDevice(Map.<String, Object>of("alertNumber", "known", "identifierHex", "ffff")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void filesReceivedBeforeAnOwnershipBoundaryAreHiddenFromTheNewAccount() throws Exception {
    var files = new MettaFiles(directory.toString(), new ObjectMapper());
    UUID id = UUID.randomUUID();
    var before = files.store(id, new byte[] {1, 2}, "before.jpg", 0);
    Thread.sleep(5);
    var boundary = java.time.Instant.now();
    Thread.sleep(5);
    var after = files.store(id, new byte[] {3, 4}, "after.jpg", 0);
    assertThat(files.visibleMetadata(id, before.id(), null).name()).isEqualTo("before.jpg");
    assertThatThrownBy(() -> files.visibleMetadata(id, before.id(), boundary))
        .isInstanceOf(java.io.IOException.class);
    assertThat(files.visibleMetadata(id, after.id(), boundary).name()).isEqualTo("after.jpg");
    // Files stored before capture times were recorded fall back to their receipt time on disk.
    var legacy = directory.resolve(id.toString()).resolve(before.id() + ".json");
    Files.writeString(legacy, "{\"id\":\"" + before.id() + "\",\"name\":\"before.jpg\",\"size\":2}");
    Files.setLastModifiedTime(legacy, java.nio.file.attribute.FileTime.from(boundary.minusSeconds(60)));
    assertThatThrownBy(() -> files.visibleMetadata(id, before.id(), boundary))
        .isInstanceOf(java.io.IOException.class);
  }

  @Test
  void transferRevokesOutstandingGrantsAndPartialUploads() throws Exception {
    var files = new MettaFiles(directory.toString(), new ObjectMapper());
    UUID id = UUID.randomUUID(), other = UUID.randomUUID();
    files.authorize(id, "alert-1", "abcd");
    files.authorize(other, "alert-2", "abcd");
    var partial = files.begin(id, "clip.mp4", 2, 8);
    files.revoke(id);
    assertThatThrownBy(() -> files.attachmentDevice(Map.<String, Object>of("alertNumber", "alert-1", "identifierHex", "abcd")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(files.attachmentDevice(Map.<String, Object>of("alertNumber", "alert-2", "identifierHex", "abcd"))).isEqualTo(other);
    assertThat(files.completed(partial)).isTrue();
    assertThatThrownBy(() -> files.chunk(partial, "clip.mp4", 0, new byte[] {1}))
        .isInstanceOf(IllegalArgumentException.class);
  }
  @Test void conflictingRetransmissionCannotOverwriteReceivedBytes()throws Exception{
    var files=new MettaFiles(directory.toString(),new ObjectMapper());var upload=files.begin(UUID.randomUUID(),"clip.mp4",2,4);
    files.chunk(upload,"clip.mp4",0,new byte[]{1,2,3});files.chunk(upload,"clip.mp4",1,new byte[]{2,3});
    assertThatThrownBy(()->files.chunk(upload,"clip.mp4",1,new byte[]{9})).isInstanceOf(IllegalArgumentException.class);
    files.chunk(upload,"clip.mp4",3,new byte[]{4});files.completion(upload,"clip.mp4",2,4);assertThat(Files.readAllBytes(files.path(upload.deviceId,upload.id))).containsExactly(1,2,3,4);
  }
  @Test void boundEvidenceCannotBeReadByANewOwnerEvenIfTheUploadArrivesAfterTransfer()throws Exception{
    var files=new MettaFiles(directory.toString(),new ObjectMapper());UUID device=UUID.randomUUID(),file=UUID.randomUUID(),organisation=UUID.randomUUID();
    var upload=files.beginBound(device,"alarm.jpg",0,4,file,organisation,null);files.chunk(upload,"alarm.jpg",0,new byte[]{1,2,3,4});files.completion(upload,"alarm.jpg",0,4);
    assertThat(files.visibleMetadata(device,file,null,organisation).id()).isEqualTo(file);
    assertThatThrownBy(()->files.visibleMetadata(device,file,null,UUID.randomUUID())).isInstanceOf(java.io.IOException.class);
    assertThatThrownBy(()->files.visibleMetadata(device,file,java.time.Instant.now().minusSeconds(60),organisation)).isInstanceOf(java.io.IOException.class);
    assertThatThrownBy(()->files.visibleMetadata(device,file,null)).isInstanceOf(java.io.IOException.class);
  }
}
