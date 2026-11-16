package com.trackpro.mettax;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "mettax_commands")
// A transferred camera's new account never sees commands issued under the previous owner (V49 boundary).
@org.hibernate.annotations.SQLRestriction(com.trackpro.security.DeviceDataBoundary.COMMAND)
public class MettaCommandLog {
  @Id @UuidGenerator public UUID id;

  @Column(nullable = false)
  public UUID deviceId;

  @Column(nullable = false)
  public String command;

  public int messageId;
  public int sequence;

  @Column(nullable = false)
  public String status;

  @Column(columnDefinition = "TEXT")
  public String arguments;

  @Column(columnDefinition = "TEXT")
  public String response;

  public Instant createdAt = Instant.now();
  public Instant updatedAt = Instant.now();
}
