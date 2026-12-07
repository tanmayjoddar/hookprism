package com.hookprism.dto;

public record VerifySignatureRequest(
        String secret,
        String type
) {
}
