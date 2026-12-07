package com.hookprism.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/**
 * Lightweight liveness endpoint used by hosting platforms (Render) and the frontend
 * cold-start detector to check whether the Java backend is awake.
 */
@RestController
public class HealthController {

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of(
                "status", "ok",
                "service", "hookprism-backend",
                "timestamp", Instant.now().toString()
        );
    }
}
