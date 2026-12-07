package com.hookprism.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public class Bin {

    private Integer id;

    @JsonProperty("bin_path")
    private String binPath;

    @JsonProperty("created_at")
    private Instant createdAt;

    @JsonProperty("chaos_config")
    private ChaosConfig chaosConfig;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getBinPath() {
        return binPath;
    }

    public void setBinPath(String binPath) {
        this.binPath = binPath;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public ChaosConfig getChaosConfig() {
        return chaosConfig;
    }

    public void setChaosConfig(ChaosConfig chaosConfig) {
        this.chaosConfig = chaosConfig;
    }
}
