package com.hookprism.controller;

import com.hookprism.model.Bin;
import com.hookprism.model.CapturedRequest;
import com.hookprism.model.ChaosConfig;
import com.hookprism.repository.BinRepository;
import com.hookprism.repository.RequestRepository;
import com.hookprism.service.RealtimeService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Manages webhook bins, request listings, Chaos Mock configuration, and deletions
 * under {@code /api/bins}, preserving full API compatibility with the React UI.
 */
@RestController
@RequestMapping("/api/bins")
public class BinController {

    private final BinRepository binRepository;
    private final RequestRepository requestRepository;
    private final RealtimeService realtimeService;

    public BinController(
            BinRepository binRepository,
            RequestRepository requestRepository,
            RealtimeService realtimeService) {
        this.binRepository = binRepository;
        this.requestRepository = requestRepository;
        this.realtimeService = realtimeService;
    }

    @GetMapping("/{binPath}/requests")
    public List<CapturedRequest> listRequests(@PathVariable String binPath) {
        return requestRepository.getAllRequestsInBin(binPath);
    }

    @GetMapping("/requests/{requestId}")
    public Map<String, Object> getRequestDetails(@PathVariable int requestId) {
        CapturedRequest request = requestRepository.getRequest(requestId);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("headers", request.getHeaders() != null ? request.getHeaders() : Collections.emptyMap());
        payload.put("body", request.getBody() != null ? request.getBody() : request.getRawBody());
        payload.put("raw_body", request.getRawBody() != null ? request.getRawBody() : "");
        payload.put("method", request.getHttpMethod());
        payload.put("path", request.getHttpPath());
        payload.put("query", request.getQueryParams() != null ? request.getQueryParams() : Collections.emptyMap());
        payload.put("received_at", request.getReceivedAt());
        payload.put("ip", request.getIp());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", String.valueOf(request.getId()));
        result.put("payload", payload);
        return result;
    }

    @PostMapping
    public List<Bin> createBin() {
        String binPath = UUID.randomUUID().toString();
        return binRepository.createBin(binPath);
    }

    @GetMapping("/{binPath}/chaos")
    public ChaosConfig getChaosConfig(@PathVariable String binPath) {
        Bin bin = binRepository.getBin(binPath);
        return bin.getChaosConfig() != null ? bin.getChaosConfig() : ChaosConfig.defaultConfig();
    }

    @PutMapping("/{binPath}/chaos")
    public ChaosConfig updateChaosConfig(
            @PathVariable String binPath,
            @RequestBody ChaosConfig chaosConfig) {
        Bin updated = binRepository.updateBinChaos(binPath, chaosConfig);
        return updated.getChaosConfig();
    }

    @DeleteMapping("/{binPath}")
    public Map<String, Object> deleteBin(@PathVariable String binPath) {
        binRepository.deleteBin(binPath);
        return Map.of("success", true);
    }

    @DeleteMapping("/{binPath}/requests/{requestId}")
    public ResponseEntity<Void> deleteRequest(
            @PathVariable String binPath,
            @PathVariable int requestId) {
        requestRepository.deleteRequest(requestId);
        realtimeService.emitRequestDeleted(binPath, String.valueOf(requestId));
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/{binPath}/requests")
    public ResponseEntity<Void> deleteAllRequests(@PathVariable String binPath) {
        requestRepository.deleteAllRequestsInBin(binPath);
        realtimeService.emitAllRequestsDeleted(binPath);
        return ResponseEntity.ok().build();
    }
}
