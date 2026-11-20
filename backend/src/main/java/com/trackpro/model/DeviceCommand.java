package com.trackpro.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A text command sent to a tracker over its GPRS link, and the reply it returned. */
@Entity
@Table(name = "device_commands")
public class DeviceCommand {
    @Id private UUID id;
    @Column(name = "device_id", nullable = false) private UUID deviceId;
    @Column(name = "actor_id") private UUID actorId;
    @Column(nullable = false, length = 80) private String label;
    @Column(name = "command_text", nullable = false, length = 200) private String commandText;
    @Column(nullable = false, length = 10) private String transport;
    @Column(name = "server_flag") private Integer serverFlag;
    @Column(nullable = false, length = 16) private String status;
    @Column(columnDefinition = "text") private String reply;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "replied_at") private Instant repliedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getDeviceId() { return deviceId; }
    public void setDeviceId(UUID deviceId) { this.deviceId = deviceId; }
    public UUID getActorId() { return actorId; }
    public void setActorId(UUID actorId) { this.actorId = actorId; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public String getCommandText() { return commandText; }
    public void setCommandText(String commandText) { this.commandText = commandText; }
    public String getTransport() { return transport; }
    public void setTransport(String transport) { this.transport = transport; }
    public Integer getServerFlag() { return serverFlag; }
    public void setServerFlag(Integer serverFlag) { this.serverFlag = serverFlag; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getReply() { return reply; }
    public void setReply(String reply) { this.reply = reply; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getRepliedAt() { return repliedAt; }
    public void setRepliedAt(Instant repliedAt) { this.repliedAt = repliedAt; }
}
