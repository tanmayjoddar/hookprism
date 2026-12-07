package com.hookprism.service;

import com.hookprism.exception.ApiException;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.URI;

/**
 * Pre-flight SSRF guard for outbound webhook replays.
 * Resolves DNS before connecting and blocks loopback, RFC-1918 private, link-local
 * (cloud metadata 169.254.169.254), carrier-grade NAT, and IPv6 local ranges.
 */
@Service
public class SsrfValidator {

    public String validateTargetUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new ApiException("Target URL must be a non-empty string", 400);
        }

        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new ApiException("Invalid URL format: " + e.getMessage(), 400);
        }

        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
            throw new ApiException("Only HTTP and HTTPS target URLs are allowed, received: " + scheme, 400);
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new ApiException("Invalid URL format: missing host", 400);
        }

        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (Exception e) {
            throw new ApiException("DNS resolution failed for hostname \"" + host + "\": " + e.getMessage(), 400);
        }

        if (addresses == null || addresses.length == 0) {
            throw new ApiException("Could not resolve hostname \"" + host + "\"", 400);
        }

        for (InetAddress addr : addresses) {
            String ip = addr.getHostAddress();
            if (isPrivateIp(ip)) {
                throw new ApiException("Access to private, loopback, or link-local address (" + ip + ") is forbidden", 400);
            }
        }

        return uri.toString();
    }

    public boolean isPrivateIp(String ip) {
        if (ip == null || ip.isBlank()) {
            return true;
        }

        String lower = ip.toLowerCase();
        if (lower.equals("127.0.0.1") || lower.equals("localhost") || lower.equals("::1")
                || lower.equals("0:0:0:0:0:0:0:1") || lower.equals("0.0.0.0") || lower.equals("::")) {
            return true;
        }

        if (lower.startsWith("::ffff:")) {
            return isPrivateIp(lower.substring("::ffff:".length()));
        }

        String[] parts = ip.split("\\.");
        if (parts.length == 4) {
            try {
                int a = Integer.parseInt(parts[0]);
                int b = Integer.parseInt(parts[1]);

                if (a == 0) return true;                          // 0.0.0.0/8
                if (a == 10) return true;                         // 10.0.0.0/8
                if (a == 127) return true;                        // 127.0.0.0/8
                if (a == 169 && b == 254) return true;            // 169.254.0.0/16 Link-local
                if (a == 172 && b >= 16 && b <= 31) return true;  // 172.16.0.0/12 Private
                if (a == 192 && b == 168) return true;            // 192.168.0.0/16 Private
                if (a == 100 && b >= 64 && b <= 127) return true; // 100.64.0.0/10 Carrier-grade NAT
                if (a >= 224) return true;                        // Multicast / Reserved
                return false;
            } catch (NumberFormatException ignored) {
                return true;
            }
        }

        return lower.startsWith("fe80:") || lower.startsWith("fc") || lower.startsWith("fd");
    }
}
