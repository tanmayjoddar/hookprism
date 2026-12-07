package com.hookprism.service;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SignatureServiceTest {

    private final SignatureService signatureService = new SignatureService();

    private String sign(String data, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : raw) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    @Test
    void verifiesValidGitHubSignature() throws Exception {
        String body = "{\"event\":\"push\"}";
        String secret = "my_gh_secret";
        String sig = "sha256=" + sign(body, secret);

        Map<String, Object> result = signatureService.verifySignature(
                body, secret, "github", Map.of("X-Hub-Signature-256", sig));

        assertEquals(true, result.get("valid"));
        assertEquals("github", result.get("type"));
        assertEquals("x-hub-signature-256", result.get("headerName"));
    }

    @Test
    void rejectsTamperedGitHubSignature() throws Exception {
        String body = "{\"event\":\"push\"}";
        String sig = "sha256=" + sign(body, "wrong_secret");

        Map<String, Object> result = signatureService.verifySignature(
                body, "real_secret", "github", Map.of("x-hub-signature-256", sig));

        assertEquals(false, result.get("valid"));
    }

    @Test
    void verifiesValidStripeSignatureWithTimestamp() throws Exception {
        String body = "{\"id\":\"evt_123\"}";
        String secret = "whsec_test_secret";
        long now = Instant.now().getEpochSecond();
        String sig = sign(now + "." + body, secret);
        String header = "t=" + now + ",v1=" + sig;

        Map<String, Object> result = signatureService.verifySignature(
                body, secret, null, Map.of("Stripe-Signature", header));

        assertEquals(true, result.get("valid"));
        assertEquals("stripe", result.get("type"));
        assertEquals(true, result.get("withinTolerance"));
    }
}
