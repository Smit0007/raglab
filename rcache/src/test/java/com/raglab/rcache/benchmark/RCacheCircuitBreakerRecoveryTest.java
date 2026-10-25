package com.raglab.rcache.benchmark;

import com.raglab.rcache.command.CommandDispatcher;
import com.raglab.rcache.server.RCacheServer;
import com.raglab.rcache.storage.RCacheStorageEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class RCacheCircuitBreakerRecoveryTest {

    private RCacheStorageEngine storageEngine;
    private CommandDispatcher dispatcher;
    private RCacheServer server;
    private com.raglab.rcache.client.RCacheClient client;
    private int port;

    @BeforeEach
    void setUp() throws Exception {
        storageEngine = new RCacheStorageEngine(true);
        dispatcher = new CommandDispatcher(storageEngine);
        server = new RCacheServer("127.0.0.1", 0, dispatcher);
        server.start();
        port = server.getPort();
        Thread.sleep(100);

        // Fast circuit breaker: failure threshold 2, reset timeout 200ms
        client = new com.raglab.rcache.client.RCacheClient(
            "127.0.0.1", port, 4, 500, 500, 2, 200L
        );
    }

    @AfterEach
    void tearDown() {
        if (client != null) client.close();
        if (server != null) server.close();
        if (storageEngine != null) storageEngine.close();
    }

    @Test
    @DisplayName("Circuit Breaker: Trips to OPEN upon consecutive failures, transitions to HALF-OPEN, and recovers to CLOSED when server restarts")
    void testCircuitBreakerTrippingAndRecovery() throws Exception {
        // 1. Initial healthy operations
        assertTrue(client.set("health_check", "ok"));
        assertEquals("ok", client.getString("health_check").orElse(null));
        assertFalse(client.isCircuitBreakerOpen());

        // 2. Shut down server to cause failures
        server.close();

        // Perform requests that fail
        client.getString("health_check");
        client.getString("health_check");

        // Circuit breaker should trip to OPEN
        assertTrue(client.isCircuitBreakerOpen(), "Circuit breaker should be OPEN after threshold failures");

        // Further request rejected immediately without attempting network connection
        Optional<String> fastFail = client.getString("health_check");
        assertTrue(fastFail.isEmpty());

        // 3. Restart server on the same port
        server = new RCacheServer("127.0.0.1", port, dispatcher);
        server.start();
        Thread.sleep(100);

        // Wait for reset timeout (200ms) to transition to HALF-OPEN
        Thread.sleep(250);

        // 4. Request succeeds and recovers circuit breaker to CLOSED
        boolean recoveredSet = client.set("recovered_key", "active_again");
        assertTrue(recoveredSet, "Request should succeed after server recovery");
        assertFalse(client.isCircuitBreakerOpen(), "Circuit breaker should reset to CLOSED after successful request");
        assertEquals("active_again", client.getString("recovered_key").orElse(null));
    }
}

