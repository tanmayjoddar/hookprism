package com.hookprism;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for the HookPrism Java Spring Boot backend.
 * Runs alongside the Node.js backend while sharing the same REST and Socket.IO contracts.
 */
@SpringBootApplication
public class HookPrismApplication {

    public static void main(String[] args) {
        SpringApplication.run(HookPrismApplication.class, args);
    }
}
