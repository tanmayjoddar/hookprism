package com.hookprism.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hookprism.exception.ApiException;
import com.hookprism.model.ReplayRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Executes outbound webhook replays safely using Java's {@link HttpClient}.
 * Enforces SSRF validation, per-IP sliding-window rate limiting, hop-by-hop header
 * stripping, 10s request timeouts, 1 MB response body truncation, and diff calculation
 * for dual-target (staging vs. production) comparisons.
 */
@Service
public class ReplayService {

    private static final Set<String> FORBIDDEN_HEADERS = Set.of(
            "host",
            "content-length",
            "connection",
            "transfer-encoding",
            "keep-alive",
            "cf-connecting-ip",
            "cf-ray",
            "cf-visitor",
            "x-forwarded-for",
            "x-forwarded-proto",
            "x-forwarded-host",
            "x-real-ip"
    );

    private static final class RateRecord {
        int count;
        long startTime;

        RateRecord(long startTime) {
            this.startTime = startTime;
        }
    }

    private final SsrfValidator ssrfValidator;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Map<String, RateRecord> rateLimitMap = new ConcurrentHashMap<>();

    private final int rateLimitMax;
    private final long rateLimitWindowMs;
    private final int timeoutMs;
    private final int maxBodyBytes;

    public ReplayService(
            SsrfValidator ssrfValidator,
            ObjectMapper objectMapper,
            @Value("${hookprism.replay.rate-limit-max:40}") int rateLimitMax,
            @Value("${hookprism.replay.rate-limit-window-ms:60000}") long rateLimitWindowMs,
            @Value("${hookprism.replay.timeout-ms:10000}") int timeoutMs,
            @Value("${hookprism.replay.max-body-bytes:1048576}") int maxBodyBytes) {
        this.ssrfValidator = ssrfValidator;
        this.objectMapper = objectMapper;
        this.rateLimitMax = rateLimitMax;
        this.rateLimitWindowMs = rateLimitWindowMs;
        this.timeoutMs = timeoutMs;
        this.maxBodyBytes = maxBodyBytes;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .build();
    }

    public boolean checkRateLimit(String clientIp) {
        String ip = (clientIp == null || clientIp.isBlank()) ? "global" : clientIp;
        long now = System.currentTimeMillis();

        RateRecord record = rateLimitMap.compute(ip, (key, existing) -> {
            if (existing == null || now - existing.startTime > rateLimitWindowMs) {
                RateRecord fresh = new RateRecord(now);
                fresh.count = 1;
                return fresh;
            }
            existing.count += 1;
            return existing;
        });

        return record.count <= rateLimitMax;
    }

    public Map<String, Object> sanitizeHeaders(Map<String, Object> headers) {
        Map<String, Object> clean = new LinkedHashMap<>();
        if (headers == null) {
            return clean;
        }
        headers.forEach((key, val) -> {
            if (key != null && !FORBIDDEN_HEADERS.contains(key.toLowerCase()) && val != null) {
                clean.put(key, val);
            }
        });
        return clean;
    }

    public String truncateBody(String text) {
        if (text == null) {
            return "";
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBodyBytes) {
            return text;
        }
        return new String(Arrays.copyOf(bytes, maxBodyBytes), StandardCharsets.UTF_8)
                + "... [truncated at 1MB]";
    }

    public ReplayRecord executeReplay(
            int requestId,
            String targetUrl,
            String method,
            Map<String, Object> headers,
            String body,
            String clientIp) {
        if (!checkRateLimit(clientIp)) {
            throw new ApiException(
                    "Replay rate limit exceeded (maximum 40 requests per minute). Please try again shortly.",
                    429
            );
        }

        String validUrl = ssrfValidator.validateTargetUrl(targetUrl);
        Map<String, Object> cleanHeaders = sanitizeHeaders(headers);
        String upperMethod = (method == null || method.isBlank()) ? "POST" : method.toUpperCase();
        String payload = body != null ? body : "";

        long startTime = System.currentTimeMillis();
        Integer responseStatus = null;
        Map<String, Object> responseHeaders = new LinkedHashMap<>();
        String responseBody = "";
        String errorMessage = null;

        try {
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(validUrl))
                    .timeout(Duration.ofMillis(timeoutMs));

            cleanHeaders.forEach((k, v) -> reqBuilder.header(k, String.valueOf(v)));

            if ("GET".equals(upperMethod) || "HEAD".equals(upperMethod)) {
                reqBuilder.method(upperMethod, HttpRequest.BodyPublishers.noBody());
            } else {
                reqBuilder.method(upperMethod, HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
            }

            HttpResponse<String> response = httpClient.send(
                    reqBuilder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );

            responseStatus = response.statusCode();
            response.headers().map().forEach((k, values) -> {
                if (values != null && !values.isEmpty()) {
                    responseHeaders.put(k.toLowerCase(), values.size() == 1 ? values.get(0) : String.join(", ", values));
                }
            });
            responseBody = truncateBody(response.body());
        } catch (HttpTimeoutException e) {
            errorMessage = "Request timed out after " + timeoutMs + "ms";
            responseStatus = 504;
        } catch (Exception e) {
            errorMessage = e.getMessage() != null ? e.getMessage() : "Network error during replay";
            responseStatus = 502;
        }

        int latencyMs = (int) (System.currentTimeMillis() - startTime);

        ReplayRecord record = new ReplayRecord();
        record.setRequestId(requestId);
        record.setTargetUrl(validUrl);
        record.setMethod(upperMethod);
        record.setHeaders(cleanHeaders);
        record.setBody(payload);
        record.setResponseStatus(responseStatus);
        record.setResponseHeaders(responseHeaders);
        record.setResponseBody(responseBody);
        record.setLatencyMs(latencyMs);
        record.setErrorMessage(errorMessage);
        record.setCreatedAt(Instant.now());
        return record;
    }

    public Map<String, Object> computeBodyDiff(String bodyA, String bodyB) {
        String strA = bodyA != null ? bodyA : "";
        String strB = bodyB != null ? bodyB : "";

        boolean isJsonA = isValidJson(strA);
        boolean isJsonB = isValidJson(strB);

        Map<String, Object> diff = new LinkedHashMap<>();
        diff.put("identical", strA.equals(strB));
        diff.put("bothJson", isJsonA && isJsonB);
        diff.put("lengthA", strA.length());
        diff.put("lengthB", strB.length());
        return diff;
    }

    public List<Map<String, Object>> computeHeaderDiffs(
            Map<String, Object> headersA,
            Map<String, Object> headersB) {
        Map<String, Object> safeA = headersA != null ? headersA : Collections.emptyMap();
        Map<String, Object> safeB = headersB != null ? headersB : Collections.emptyMap();

        Set<String> allKeys = new TreeSet<>();
        safeA.keySet().forEach(k -> allKeys.add(k.toLowerCase()));
        safeB.keySet().forEach(k -> allKeys.add(k.toLowerCase()));

        List<Map<String, Object>> diffs = new ArrayList<>();
        for (String key : allKeys) {
            Object valA = safeA.get(key);
            Object valB = safeB.get(key);
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", key);
            entry.put("valA", valA);
            entry.put("valB", valB);
            entry.put("match", valA == null ? valB == null : valA.equals(valB));
            diffs.add(entry);
        }
        return diffs;
    }

    private boolean isValidJson(String str) {
        if (str.isBlank()) {
            return false;
        }
        try {
            objectMapper.readTree(str);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
