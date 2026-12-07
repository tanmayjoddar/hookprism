package com.hookprism.service;

import com.hookprism.exception.ApiException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SsrfValidatorTest {

    private final SsrfValidator validator = new SsrfValidator();

    @Test
    void blocksPrivateAndLoopbackIps() {
        assertTrue(validator.isPrivateIp("127.0.0.1"));
        assertTrue(validator.isPrivateIp("localhost"));
        assertTrue(validator.isPrivateIp("::1"));
        assertTrue(validator.isPrivateIp("10.0.0.5"));
        assertTrue(validator.isPrivateIp("172.16.0.1"));
        assertTrue(validator.isPrivateIp("172.31.255.254"));
        assertTrue(validator.isPrivateIp("192.168.1.1"));
        assertTrue(validator.isPrivateIp("169.254.169.254"));
        assertTrue(validator.isPrivateIp("100.64.0.1"));
        assertTrue(validator.isPrivateIp("::ffff:127.0.0.1"));
        assertTrue(validator.isPrivateIp("fe80::1"));
    }

    @Test
    void allowsPublicIps() {
        assertFalse(validator.isPrivateIp("8.8.8.8"));
        assertFalse(validator.isPrivateIp("1.1.1.1"));
        assertFalse(validator.isPrivateIp("172.32.0.1"));
        assertFalse(validator.isPrivateIp("192.169.1.1"));
    }

    @Test
    void rejectsNonHttpSchemesAndLocalhostUrls() {
        ApiException fileEx = assertThrows(ApiException.class,
                () -> validator.validateTargetUrl("file:///etc/passwd"));
        assertEquals(400, fileEx.getStatusCode());

        ApiException localEx = assertThrows(ApiException.class,
                () -> validator.validateTargetUrl("http://127.0.0.1:8080/internal"));
        assertEquals(400, localEx.getStatusCode());

        ApiException metaEx = assertThrows(ApiException.class,
                () -> validator.validateTargetUrl("http://169.254.169.254/latest/meta-data"));
        assertEquals(400, metaEx.getStatusCode());
    }
}
