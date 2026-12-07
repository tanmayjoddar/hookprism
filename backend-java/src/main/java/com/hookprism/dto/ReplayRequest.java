package com.hookprism.dto;

import java.util.Map;

public record ReplayRequest(
        String targetUrl,
        String method,
        Map<String, Object> headers,
        Object body
) {
}
