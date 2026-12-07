package com.hookprism.service;

import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Verifies cryptographic webhook signatures for GitHub (x-hub-signature-256)
 * and Stripe (stripe-signature with t= timestamp drift tolerance) using constant-time
 * byte comparison ({@link MessageDigest#isEqual}) to prevent timing side-channel attacks.
 */
@Service
public class SignatureService {

    private static final int DEFAULT_TOLERANCE_SECONDS = 300;

    public Map<String, Object> verifySignature(String rawBody, String secret, String type, Map<String, Object> headers) {
        Map<String, String> normHeaders = new HashMap<>();
        if (headers != null) {
            headers.forEach((k, v) -> {
                if (k != null && v != null) {
                    normHeaders.put(k.toLowerCase(), String.valueOf(v));
                }
            });
        }

        boolean isGitHub = "github".equalsIgnoreCase(type)
                || ((type == null || type.isBlank()) && normHeaders.containsKey("x-hub-signature-256"));
        if (isGitHub) {
            return verifyGitHubSignature(rawBody, secret, normHeaders.get("x-hub-signature-256"));
        }

        boolean isStripe = "stripe".equalsIgnoreCase(type)
                || ((type == null || type.isBlank()) && normHeaders.containsKey("stripe-signature"));
        if (isStripe) {
            return verifyStripeSignature(rawBody, secret, normHeaders.get("stripe-signature"), DEFAULT_TOLERANCE_SECONDS);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("valid", false);
        result.put("error", "No recognized webhook signature header found (x-hub-signature-256 or stripe-signature)");
        return result;
    }

    public Map<String, Object> verifyGitHubSignature(String rawBody, String secret, String signatureHeader) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (signatureHeader == null || signatureHeader.isBlank()) {
            result.put("valid", false);
            result.put("type", "github");
            result.put("error", "Missing x-hub-signature-256 header");
            return result;
        }

        String cleanHeader = signatureHeader.trim();
        String prefix = "sha256=";
        String receivedHash = cleanHeader.startsWith(prefix)
                ? cleanHeader.substring(prefix.length())
                : cleanHeader;

        String computedHash = hmacSha256Hex(rawBody != null ? rawBody : "", secret);
        boolean valid = safeCompare(computedHash.toLowerCase(), receivedHash.toLowerCase());

        result.put("valid", valid);
        result.put("type", "github");
        result.put("headerName", "x-hub-signature-256");
        result.put("receivedSignature", cleanHeader);
        result.put("computedSignature", "sha256=" + computedHash);
        result.put("algorithm", "HMAC-SHA256");
        return result;
    }

    public Map<String, Object> verifyStripeSignature(
            String rawBody, String secret, String signatureHeader, int toleranceSeconds) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (signatureHeader == null || signatureHeader.isBlank()) {
            result.put("valid", false);
            result.put("type", "stripe");
            result.put("error", "Missing stripe-signature header");
            return result;
        }

        String timestamp = null;
        List<String> signatures = new ArrayList<>();

        for (String part : signatureHeader.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length == 2) {
                if ("t".equals(kv[0]) && timestamp == null) {
                    timestamp = kv[1];
                } else if ("v1".equals(kv[0])) {
                    signatures.add(kv[1]);
                }
            }
        }

        if (timestamp == null || signatures.isEmpty()) {
            result.put("valid", false);
            result.put("type", "stripe");
            result.put("error", "Invalid stripe-signature format (expected t=...,v1=...)");
            return result;
        }

        String payload = timestamp + "." + (rawBody != null ? rawBody : "");
        String computedHash = hmacSha256Hex(payload, secret);

        boolean matchFound = signatures.stream().anyMatch(sig -> safeCompare(sig, computedHash));

        long now = Instant.now().getEpochSecond();
        long timestampNum = 0;
        long drift = Long.MAX_VALUE;
        boolean withinTolerance = false;
        try {
            timestampNum = Long.parseLong(timestamp);
            drift = Math.abs(now - timestampNum);
            withinTolerance = drift <= toleranceSeconds;
        } catch (NumberFormatException ignored) {
            // Keep default invalid drift values
        }

        result.put("valid", matchFound);
        result.put("type", "stripe");
        result.put("headerName", "stripe-signature");
        result.put("receivedSignatures", signatures);
        result.put("computedSignature", computedHash);
        result.put("timestamp", timestampNum);
        result.put("driftSeconds", drift);
        result.put("withinTolerance", withinTolerance);
        result.put("algorithm", "HMAC-SHA256 (t.payload)");
        return result;
    }

    private String hmacSha256Hex(String data, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            SecretKeySpec keySpec = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            mac.init(keySpec);
            byte[] rawHmac = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(rawHmac.length * 2);
            for (byte b : rawHmac) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", e);
        }
    }

    private boolean safeCompare(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8)
        );
    }
}
