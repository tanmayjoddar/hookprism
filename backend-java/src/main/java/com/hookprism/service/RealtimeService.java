package com.hookprism.service;

import com.corundumstudio.socketio.SocketIOServer;
import com.hookprism.model.CapturedRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Broadcasts bin lifecycle events (newRequest, requestDeleted, allRequestsDeleted)
 * to connected frontend clients in the matching Socket.IO room.
 * Gracefully no-ops when Socket.IO is disabled (e.g. during unit/integration tests).
 */
@Service
public class RealtimeService {

    private final SocketIOServer socketIOServer;

    public RealtimeService(ObjectProvider<SocketIOServer> socketIOServerProvider) {
        this.socketIOServer = socketIOServerProvider.getIfAvailable();
    }

    public void emitNewRequest(String binPath, CapturedRequest request) {
        if (socketIOServer != null) {
            socketIOServer.getRoomOperations(binPath).sendEvent("newRequest", request);
        }
    }

    public void emitRequestDeleted(String binPath, String requestId) {
        if (socketIOServer != null) {
            socketIOServer.getRoomOperations(binPath).sendEvent("requestDeleted", requestId);
        }
    }

    public void emitAllRequestsDeleted(String binPath) {
        if (socketIOServer != null) {
            socketIOServer.getRoomOperations(binPath).sendEvent("allRequestsDeleted");
        }
    }
}
