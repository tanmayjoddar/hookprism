package com.hookprism.dto;

import java.util.Map;

public record DualReplayRequest(
        String targetUrlA,
        String targetUrlB,
        String method,
        Map<String, Object> headers,
        Object body
) {
}
