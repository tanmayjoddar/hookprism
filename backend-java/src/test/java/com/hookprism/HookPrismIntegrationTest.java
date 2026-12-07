package com.hookprism;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HookPrismIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void fullWebhookLifecycleWorksEndToEnd() throws Exception {
        // 1. Health check
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.service").value("hookprism-backend"));

        // 2. Create a bin
        MvcResult createBinRes = mockMvc.perform(post("/api/bins"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].bin_path").isNotEmpty())
                .andReturn();

        JsonNode binArray = objectMapper.readTree(createBinRes.getResponse().getContentAsString());
        String binPath = binArray.get(0).get("bin_path").asText();

        // 3. Send webhook to capture endpoint
        mockMvc.perform(post("/api/endpoints/" + binPath + "/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Custom-Webhook", "hookprism-test")
                        .content("{\"event\":\"order.created\",\"amount\":99.99}"))
                .andExpect(status().isOk())
                .andExpect(content().string("OK"));

        // 4. List requests in bin
        MvcResult listRes = mockMvc.perform(get("/api/bins/" + binPath + "/requests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].http_method").value("POST"))
                .andReturn();

        int requestId = objectMapper.readTree(listRes.getResponse().getContentAsString())
                .get(0).get("id").asInt();

        // 5. Fetch request details (frontend compatibility shape)
        mockMvc.perform(get("/api/bins/requests/" + requestId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(String.valueOf(requestId)))
                .andExpect(jsonPath("$.payload.method").value("POST"))
                .andExpect(jsonPath("$.payload.body.event").value("order.created"));

        // 6. SSRF protection blocks private target replay
        mockMvc.perform(post("/api/requests/" + requestId + "/replay")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetUrl\":\"http://127.0.0.1:8080/admin\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("forbidden")));

        // 7. Configure Chaos Mock and verify simulated 429 response
        mockMvc.perform(put("/api/bins/" + binPath + "/chaos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true,\"statusCode\":429,\"responseBody\":\"Rate limited\",\"delayMs\":0,\"failureRate\":0,\"failureStatusCode\":500}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.statusCode").value(429));

        mockMvc.perform(post("/api/endpoints/" + binPath + "/retry-test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ping\":true}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string("Rate limited"));

        // 8. Signature verification on a signed GitHub webhook
        String signedBody = "{\"action\":\"opened\"}";
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(
                "gh_secret".getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] rawHmac = mac.doFinal(signedBody.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder("sha256=");
        for (byte b : rawHmac) {
            hex.append(String.format("%02x", b));
        }

        mockMvc.perform(post("/api/endpoints/" + binPath + "/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Hub-Signature-256", hex.toString())
                        .content(signedBody))
                .andExpect(status().isTooManyRequests());

        MvcResult listAfterGh = mockMvc.perform(get("/api/bins/" + binPath + "/requests"))
                .andExpect(status().isOk())
                .andReturn();
        int ghRequestId = objectMapper.readTree(listAfterGh.getResponse().getContentAsString())
                .get(0).get("id").asInt();

        mockMvc.perform(post("/api/requests/" + ghRequestId + "/verify-signature")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"secret\":\"gh_secret\",\"type\":\"github\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.type").value("github"));

        // 9. Dual replay validation
        mockMvc.perform(post("/api/requests/" + ghRequestId + "/dual-replay")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetUrlA\":\"https://example.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("required")));

        // 10. Clear all requests
        mockMvc.perform(delete("/api/bins/" + binPath + "/requests"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/bins/" + binPath + "/requests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }
}
