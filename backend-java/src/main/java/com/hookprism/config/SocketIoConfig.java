package com.hookprism.config;

import com.corundumstudio.socketio.SocketIOServer;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configures an embedded Netty Socket.IO server so the existing React frontend
 * (which uses socket.io-client) receives live webhook events by joining bin rooms.
 */
@Configuration
@ConditionalOnProperty(name = "hookprism.socketio.enabled", havingValue = "true", matchIfMissing = true)
public class SocketIoConfig {

    private static final Logger log = LoggerFactory.getLogger(SocketIoConfig.class);

    private SocketIOServer server;

    @Bean
    public SocketIOServer socketIOServer(
            @Value("${hookprism.socketio.host:0.0.0.0}") String host,
            @Value("${hookprism.socketio.port:9092}") int port) {
        com.corundumstudio.socketio.Configuration config = new com.corundumstudio.socketio.Configuration();
        config.setHostname(host);
        config.setPort(port);
        config.setOrigin("*");

        server = new SocketIOServer(config);

        server.addEventListener("joinBinRoom", String.class, (client, binPath, ack) -> {
            if (binPath != null && !binPath.isBlank()) {
                client.joinRoom(binPath);
            }
        });

        server.addEventListener("leaveBinRoom", String.class, (client, binPath, ack) -> {
            if (binPath != null && !binPath.isBlank()) {
                client.leaveRoom(binPath);
            }
        });

        server.start();
        log.info("Socket.IO server started on {}:{}", host, port);
        return server;
    }

    @PreDestroy
    public void stopServer() {
        if (server != null) {
            server.stop();
        }
    }
}
