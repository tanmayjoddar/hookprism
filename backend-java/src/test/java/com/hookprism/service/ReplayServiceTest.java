package com.hookprism.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ReplayServiceTest {

    private final ReplayService replayService = new ReplayService(
            new SsrfValidator(),
            new ObjectMapper(),
            40,
            60_000,
            10_000,
            1024 * 1024
    );

    @Test
    void stripsForbiddenHopByHopHeaders() {
        Map<String, Object> input = Map.of(
                "Host", "evil.internal",
                "Content-Length", "999",
                "Connection", "keep-alive",
                "X-Forwarded-For", "1.2.3.4",
                "Content-Type", "application/json",
                "X-Custom-Header", "ok"
        );

        Map<String, Object> clean = replayService.sanitizeHeaders(input);

        assertFalse(clean.containsKey("Host"));
        assertFalse(clean.containsKey("Content-Length"));
        assertFalse(clean.containsKey("Connection"));
        assertFalse(clean.containsKey("X-Forwarded-For"));
        assertEquals("application/json", clean.get("Content-Type"));
        assertEquals("ok", clean.get("X-Custom-Header"));
    }

    @Test
    void computesBodyAndHeaderDiffs() {
        Map<String, Object> bodyDiff = replayService.computeBodyDiff(
                "{\"ok\":true}",
                "{\"ok\":false}"
        );
        assertEquals(false, bodyDiff.get("identical"));
        assertEquals(true, bodyDiff.get("bothJson"));

        List<Map<String, Object>> headerDiffs = replayService.computeHeaderDiffs(
                Map.of("content-type", "application/json", "x-env", "staging"),
                Map.of("content-type", "application/json", "x-env", "prod")
        );
        assertEquals(2, headerDiffs.size());
        assertEquals(true, headerDiffs.get(0).get("match"));
        assertEquals(false, headerDiffs.get(1).get("match"));
    }

    @Test
    void enforcesPerIpRateLimit() {
        for (int i = 0; i < 40; i++) {
            assertTrue(replayService.checkRateLimit("198.51.100.10"));
        }
        assertFalse(replayService.checkRateLimit("198.51.100.10"));
        assertTrue(replayService.checkRateLimit("198.51.100.11"));
    }
}
