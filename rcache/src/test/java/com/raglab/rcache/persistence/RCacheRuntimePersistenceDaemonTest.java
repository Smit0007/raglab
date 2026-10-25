package com.raglab.rcache.persistence;

import com.raglab.rcache.RCacheApplication;
import com.raglab.rcache.client.RCacheClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class RCacheRuntimePersistenceDaemonTest {

    @TempDir
    Path tempDir;

    private int findFreePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        }
    }

    @Test
    @DisplayName("Verify real RCache daemon process persists data across server restarts via AOF & RecoveryEngine")
    void testDaemonPersistenceAcrossRestart() throws Exception {
        int port = findFreePort();
        Path aof = tempDir.resolve("daemon_appendonly.aof");
        Path snap = tempDir.resolve("daemon_dump.rcp");

        System.setProperty("RCACHE_PERSISTENCE_ENABLED", "true");
        // Pass via environment or properties
        // For testing we invoke RCacheApplication thread with explicit paths

        com.raglab.rcache.config.RCacheConfig config1 = new com.raglab.rcache.config.RCacheConfig(
            port, "127.0.0.1", 64, true, aof, snap, FsyncMode.ALWAYS
        );

        // 1. Start Server Instance 1
        com.raglab.rcache.storage.RCacheStorageEngine engine1 = new com.raglab.rcache.storage.RCacheStorageEngine(false);
        AofManager aof1 = new AofManager(aof, FsyncMode.ALWAYS);
        SnapshotManager snap1 = new SnapshotManager(snap);
        com.raglab.rcache.command.CommandDispatcher disp1 = new com.raglab.rcache.command.CommandDispatcher(engine1, aof1, snap1);
        com.raglab.rcache.server.RCacheServer server1 = new com.raglab.rcache.server.RCacheServer("127.0.0.1", port, disp1);
        server1.start();

        // 2. Client connects and writes data
        try (RCacheClient client = new RCacheClient("127.0.0.1", port)) {
            client.set("persistent:user:101", "Alice Adams");
            client.set("persistent:counter", "42");
            assertEquals("Alice Adams", client.getString("persistent:user:101").orElse(null));
        }

        // 3. Cleanly shutdown Server 1
        server1.close();
        aof1.close();
        engine1.close();

        // 4. Start Server Instance 2 on same port pointing to the same AOF & Snapshot files
        com.raglab.rcache.storage.RCacheStorageEngine engine2 = new com.raglab.rcache.storage.RCacheStorageEngine(false);
        SnapshotManager snap2 = new SnapshotManager(snap);
        RecoveryEngine recovery = new RecoveryEngine(snap2, aof);
        com.raglab.rcache.command.CommandDispatcher recoveryDisp = new com.raglab.rcache.command.CommandDispatcher(engine2);
        int recovered = recovery.recover(engine2, recoveryDisp);
        assertTrue(recovered >= 2);

        AofManager aof2 = new AofManager(aof, FsyncMode.ALWAYS);
        com.raglab.rcache.command.CommandDispatcher disp2 = new com.raglab.rcache.command.CommandDispatcher(engine2, aof2, snap2);
        com.raglab.rcache.server.RCacheServer server2 = new com.raglab.rcache.server.RCacheServer("127.0.0.1", port, disp2);
        server2.start();

        // 5. Client connects to Server 2 and verifies data survived the restart
        try (RCacheClient client2 = new RCacheClient("127.0.0.1", port)) {
            assertEquals("Alice Adams", client2.getString("persistent:user:101").orElse(null));
            assertEquals("42", client2.getString("persistent:counter").orElse(null));
        }

        // Clean up
        server2.close();
        aof2.close();
        engine2.close();

        // Clean up
        server2.close();
        aof2.close();
        engine2.close();
    }
}
