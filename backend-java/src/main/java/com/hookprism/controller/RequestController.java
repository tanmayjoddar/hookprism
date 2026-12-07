package com.hookprism.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hookprism.dto.DualReplayRequest;
import com.hookprism.dto.ReplayRequest;
import com.hookprism.dto.VerifySignatureRequest;
import com.hookprism.exception.ApiException;
import com.hookprism.model.CapturedRequest;
import com.hookprism.model.ReplayRecord;
import com.hookprism.repository.ReplayRepository;
import com.hookprism.repository.RequestRepository;
import com.hookprism.service.ReplayService;
import com.hookprism.service.SignatureService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Handles inspection, single-target replay (with edit-then-replay overrides),
 * concurrent dual-target diffing, and HMAC-SHA256 signature verification under {@code /api/requests}.
 */
@RestController
@RequestMapping("/api/requests")
public class RequestController {

    private final RequestRepository requestRepository;
    private final ReplayRepository replayRepository;
    private final ReplayService replayService;
    private final SignatureService signatureService;
    private final ObjectMapper objectMapper;

    public RequestController(
            RequestRepository requestRepository,
            ReplayRepository replayRepository,
            ReplayService replayService,
            SignatureService signatureService,
            ObjectMapper objectMapper) {
        this.requestRepository = requestRepository;
        this.replayRepository = replayRepository;
        this.replayService = replayService;
        this.signatureService = signatureService;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/{id}")
    public CapturedRequest getRequest(@PathVariable int id) {
        return requestRepository.getRequest(id);
    }

    @GetMapping("/{id}/replays")
    public List<ReplayRecord> getReplays(@PathVariable int id) {
        return replayRepository.getReplaysForRequest(id);
    }

    @PostMapping("/{id}/replay")
    public ReplayRecord replayRequest(
            @PathVariable int id,
            @RequestBody ReplayRequest req,
            HttpServletRequest servletRequest) {
        if (req.targetUrl() == null || req.targetUrl().isBlank()) {
            throw new ApiException("targetUrl is required", 400);
        }

        CapturedRequest stored = requestRepository.getRequest(id);
        String method = resolveMethod(req.method(), stored);
        Map<String, Object> headers = resolveHeaders(req.headers(), stored);
        String body = resolveBody(req.body(), stored);
        String clientIp = extractClientIp(servletRequest);

        ReplayRecord executed = replayService.executeReplay(
                stored.getId(),
                req.targetUrl(),
                method,
                headers,
                body,
                clientIp
        );
        return replayRepository.saveReplay(executed);
    }

    @PostMapping("/{id}/dual-replay")
    public Map<String, Object> dualReplayRequest(
            @PathVariable int id,
            @RequestBody DualReplayRequest req,
            HttpServletRequest servletRequest) {
        if (req.targetUrlA() == null || req.targetUrlA().isBlank()
                || req.targetUrlB() == null || req.targetUrlB().isBlank()) {
            throw new ApiException("Both targetUrlA and targetUrlB are required for dual replay", 400);
        }

        CapturedRequest stored = requestRepository.getRequest(id);
        String method = resolveMethod(req.method(), stored);
        Map<String, Object> headers = resolveHeaders(req.headers(), stored);
        String body = resolveBody(req.body(), stored);
        String clientIp = extractClientIp(servletRequest);

        CompletableFuture<ReplayRecord> futureA = CompletableFuture.supplyAsync(() ->
                replayService.executeReplay(stored.getId(), req.targetUrlA(), method, headers, body, clientIp));
        CompletableFuture<ReplayRecord> futureB = CompletableFuture.supplyAsync(() ->
                replayService.executeReplay(stored.getId(), req.targetUrlB(), method, headers, body, clientIp));

        ReplayRecord resultA;
        ReplayRecord resultB;
        try {
            resultA = futureA.join();
            resultB = futureB.join();
        } catch (java.util.concurrent.CompletionException e) {
            if (e.getCause() instanceof ApiException apiEx) {
                throw apiEx;
            }
            throw new ApiException(e.getCause() != null ? e.getCause().getMessage() : e.getMessage(), 500);
        }

        ReplayRecord savedA = replayRepository.saveReplay(resultA);
        ReplayRecord savedB = replayRepository.saveReplay(resultB);

        boolean statusMatch = Objects.equals(resultA.getResponseStatus(), resultB.getResponseStatus());
        int latA = resultA.getLatencyMs() != null ? resultA.getLatencyMs() : 0;
        int latB = resultB.getLatencyMs() != null ? resultB.getLatencyMs() : 0;

        Map<String, Object> bodyDiff = replayService.computeBodyDiff(
                resultA.getResponseBody(),
                resultB.getResponseBody()
        );
        List<Map<String, Object>> headerDiffs = replayService.computeHeaderDiffs(
                resultA.getResponseHeaders(),
                resultB.getResponseHeaders()
        );

        Map<String, Object> diff = new LinkedHashMap<>();
        diff.put("statusMatch", statusMatch);
        diff.put("statusA", resultA.getResponseStatus());
        diff.put("statusB", resultB.getResponseStatus());
        diff.put("latencyA", latA);
        diff.put("latencyB", latB);
        diff.put("latencyDeltaMs", latA - latB);
        diff.put("bodyIdentical", bodyDiff.get("identical"));
        diff.put("bodyDiff", bodyDiff);
        diff.put("headerDiffs", headerDiffs);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("targetA", savedA);
        response.put("targetB", savedB);
        response.put("diff", diff);
        return response;
    }

    @PostMapping("/{id}/verify-signature")
    public Map<String, Object> verifySignature(
            @PathVariable int id,
            @RequestBody VerifySignatureRequest req) {
        if (req.secret() == null || req.secret().isBlank()) {
            throw new ApiException("Secret is required to verify signature", 400);
        }

        CapturedRequest stored = requestRepository.getRequest(id);
        String rawBody = resolveBody(null, stored);
        Map<String, Object> headers = stored.getHeaders() != null
                ? stored.getHeaders()
                : Collections.emptyMap();

        return signatureService.verifySignature(rawBody, req.secret(), req.type(), headers);
    }

    private String resolveMethod(String customMethod, CapturedRequest stored) {
        if (customMethod != null && !customMethod.isBlank()) {
            return customMethod;
        }
        return stored.getHttpMethod() != null ? stored.getHttpMethod() : "POST";
    }

    private Map<String, Object> resolveHeaders(Map<String, Object> customHeaders, CapturedRequest stored) {
        if (customHeaders != null) {
            return customHeaders;
        }
        return stored.getHeaders() != null ? stored.getHeaders() : Collections.emptyMap();
    }

    private String resolveBody(Object customBody, CapturedRequest stored) {
        if (customBody != null) {
            if (customBody instanceof String str) {
                return str;
            }
            try {
                return objectMapper.writeValueAsString(customBody);
            } catch (Exception e) {
                return String.valueOf(customBody);
            }
        }
        if (stored.getRawBody() != null && !stored.getRawBody().isEmpty()) {
            return stored.getRawBody();
        }
        if (stored.getBody() != null) {
            if (stored.getBody() instanceof String str) {
                return str;
            }
            try {
                return objectMapper.writeValueAsString(stored.getBody());
            } catch (Exception e) {
                return String.valueOf(stored.getBody());
            }
        }
        return "";
    }

    private String extractClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("x-forwarded-for");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded;
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "";
    }
}
