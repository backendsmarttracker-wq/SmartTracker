package com.trackpro.model;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
@Entity @Table(name="alert_rule_state",indexes=@Index(name="idx_alert_state_device",columnList="device_id"))
public class AlertRuleState {
    @Id @Column(name="state_key",length=200) String key;
    @Column(name="device_id",nullable=false) UUID device;
    @Column(nullable=false,columnDefinition="TEXT") String payload;
    @Column(name="expires_at",nullable=false) Instant expires;
}
