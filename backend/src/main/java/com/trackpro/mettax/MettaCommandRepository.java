package com.trackpro.mettax;

import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MettaCommandRepository extends JpaRepository<MettaCommandLog, UUID> {
  Page<MettaCommandLog> findByDeviceIdOrderByCreatedAtDesc(UUID deviceId, Pageable pageable);

  List<MettaCommandLog> findByDeviceIdAndSequenceAndStatusIn(
      UUID deviceId, int sequence, Collection<String> statuses);

  List<MettaCommandLog> findByStatusInAndCreatedAtBefore(
      Collection<String> statuses, Instant cutoff);
}
