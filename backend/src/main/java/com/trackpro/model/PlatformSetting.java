package com.trackpro.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "platform_settings")
public class PlatformSetting {
    @Id @Column(name = "setting_key", length = 80) private String key;
    @Column(nullable = false, columnDefinition = "TEXT") private String payload;
    @Version private long version;

    protected PlatformSetting() {}
    public PlatformSetting(String key, String payload) { this.key = key; this.payload = payload; }
    public String getKey() { return key; }
    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
}
