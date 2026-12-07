package com.hookprism.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hookprism.model.Bin;
import com.hookprism.model.CapturedRequest;
import com.hookprism.model.ChaosConfig;
import com.hookprism.repository.BinRepository;
import com.hookprism.repository.RequestRepository;
import com.hookprism.service.RealtimeService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Catch-all webhook ingestion endpoint ({@code /api/endpoints/{binPath}/**}).
 * Captures every HTTP method, raw body, headers, query parameters, and client IP,
 * broadcasts the event over Socket.IO, and responds according to the bin's Chaos Mock rules.
 */
@RestController
public class EndpointController {

    private static final int MAX_CHAOS_DELAY_MS = 10_000;

    private final BinRepository binRepository;
    private final RequestRepository requestRepository;
    private final RealtimeService realtimeService;
    private final ObjectMapper objectMapper;

    public EndpointController(
            BinRepository binRepository,
            RequestRepository requestRepository,
            RealtimeService realtimeService,
            ObjectMapper objectMapper) {
        this.binRepository = binRepository;
        this.requestRepository = requestRepository;
        this.realtimeService = realtimeService;
        this.objectMapper = objectMapper;
    }

    @RequestMapping({"/api/endpoints/{binPath}", "/api/endpoints/{binPath}/**"})
    public ResponseEntity<String> captureWebhook(
            @PathVariable String binPath,
            HttpServletRequest request) throws IOException {
        Bin bin = binRepository.getBin(binPath);
        ChaosConfig chaos = bin.getChaosConfig() != null ? bin.getChaosConfig() : ChaosConfig.defaultConfig();

        String rawBody = readRawBody(request);
        Object parsedBody = parseJsonIfApplicable(rawBody);

        Map<String, Object> headers = extractHeaders(request);
        Map<String, Object> queryParams = extractQueryParams(request);
        String fullPath = buildOriginalUrl(request);
        String clientIp = extractClientIp(request);

        CapturedRequest saved = requestRepository.createRequest(
                bin.getId(),
                request.getMethod(),
                fullPath,
                headers,
                queryParams,
                rawBody,
                parsedBody,
                clientIp
        );

        realtimeService.emitNewRequest(binPath, saved);
        return applyChaosResponse(chaos);
    }

    private ResponseEntity<String> applyChaosResponse(ChaosConfig chaos) {
        if (!chaos.isEnabled()) {
            return ResponseEntity.ok("OK");
        }

        int delayMs = Math.max(0, Math.min(chaos.getDelayMs(), MAX_CHAOS_DELAY_MS));
        if (delayMs > 0) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        double failureRate = chaos.getFailureRate();
        if (failureRate > 0 && ThreadLocalRandom.current().nextDouble(100.0) < failureRate) {
            int failStatus = chaos.getFailureStatusCode() > 0 ? chaos.getFailureStatusCode() : 500;
            String failBody = chaos.getFailureResponseBody() != null
                    ? chaos.getFailureResponseBody()
                    : (chaos.getResponseBody() != null ? chaos.getResponseBody() : "Chaos Mock Simulated Failure");
            return ResponseEntity.status(failStatus).body(failBody);
        }

        int status = chaos.getStatusCode() > 0 ? chaos.getStatusCode() : 200;
        String body = chaos.getResponseBody() != null ? chaos.getResponseBody() : "OK";
        return ResponseEntity.status(status).body(body);
    }

    private String readRawBody(HttpServletRequest request) throws IOException {
        byte[] bytes = request.getInputStream().readAllBytes();
        return bytes.length == 0 ? "" : new String(bytes, StandardCharsets.UTF_8);
    }

    private Object parseJsonIfApplicable(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return null;
        }
        String trimmed = rawBody.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            try {
                return objectMapper.readValue(trimmed, Object.class);
            } catch (Exception ignored) {
                return rawBody;
            }
        }
        return rawBody;
    }

    private Map<String, Object> extractHeaders(HttpServletRequest request) {
        Map<String, Object> headers = new LinkedHashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        if (names != null) {
            while (names.hasMoreElements()) {
                String name = names.nextElement();
                headers.put(name.toLowerCase(), request.getHeader(name));
            }
        }
        return headers;
    }

    private Map<String, Object> extractQueryParams(HttpServletRequest request) {
        Map<String, Object> query = new LinkedHashMap<>();
        request.getParameterMap().forEach((key, values) -> {
            if (values != null && values.length == 1) {
                query.put(key, values[0]);
            } else if (values != null && values.length > 1) {
                query.put(key, values);
            }
        });
        return query;
    }

    private String buildOriginalUrl(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String qs = request.getQueryString();
        return (qs != null && !qs.isBlank()) ? uri + "?" + qs : uri;
    }

    private String extractClientIp(HttpServletRequest request) {
        String cfIp = request.getHeader("cf-connecting-ip");
        if (cfIp != null && !cfIp.isBlank()) return cfIp;

        String realIp = request.getHeader("x-real-ip");
        if (realIp != null && !realIp.isBlank()) return realIp;

        String forwarded = request.getHeader("x-forwarded-for");
        if (forwarded != null && !forwarded.isBlank()) return forwarded;

        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "";
    }
}
