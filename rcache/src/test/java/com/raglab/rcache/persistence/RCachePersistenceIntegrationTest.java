package com.raglab.rcache.persistence;

import com.raglab.rcache.command.CommandDispatcher;
import com.raglab.rcache.protocol.RcpFrame;
import com.raglab.rcache.storage.RCacheStorageEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RCachePersistenceIntegrationTest {

    @TempDir
    Path tempDir;

    private Path aofPath;
    private Path snapshotPath;

    @BeforeEach
    void setUp() {
        aofPath = tempDir.resolve("appendonly.aof");
        snapshotPath = tempDir.resolve("dump.rcp");
    }

    @Test
    @DisplayName("AOF with fsync=ALWAYS persists SET, INCR and DEL commands to disk")
    void testAofAlwaysFsync() throws IOException {
        RCacheStorageEngine engine = new RCacheStorageEngine(false);
        try (AofManager aof = new AofManager(aofPath, FsyncMode.ALWAYS)) {
            CommandDispatcher dispatcher = new CommandDispatcher(engine, aof, null);

            // 1. SET k1 "v1"
            RcpFrame setCmd = makeArray("SET", "k1", "v1");
            RcpFrame setRes = dispatcher.dispatch(setCmd);
            assertInstanceOf(RcpFrame.SimpleStringFrame.class, setRes);

            // 2. INCR counter
            RcpFrame incrCmd = makeArray("INCR", "counter");
            dispatcher.dispatch(incrCmd);

            // 3. SET k2 "v2"
            dispatcher.dispatch(makeArray("SET", "k2", "v2"));

            // 4. DEL k2
            dispatcher.dispatch(makeArray("DEL", "k2"));
        }

        assertTrue(Files.exists(aofPath));
        assertTrue(Files.size(aofPath) > 0);

        // Crash replay into a brand new engine
        RCacheStorageEngine recoveryEngine = new RCacheStorageEngine(false);
        CommandDispatcher recoveryDispatcher = new CommandDispatcher(recoveryEngine);
        RecoveryEngine recovery = new RecoveryEngine(null, aofPath);
        int replayed = recovery.recover(recoveryEngine, recoveryDispatcher);

        assertEquals(4, replayed);
        assertEquals("v1", new String(recoveryEngine.get("k1"), StandardCharsets.UTF_8));
        assertEquals("1", new String(recoveryEngine.get("counter"), StandardCharsets.UTF_8));
        assertNull(recoveryEngine.get("k2"));
    }

    @Test
    @DisplayName("Snapshot SAVE generates dump.rcp and restores state accurately")
    void testSnapshotSaveAndRestore() throws IOException {
        RCacheStorageEngine engine = new RCacheStorageEngine(false);
        SnapshotManager snapshotManager = new SnapshotManager(snapshotPath);
        CommandDispatcher dispatcher = new CommandDispatcher(engine, null, snapshotManager);

        dispatcher.dispatch(makeArray("SET", "user:1", "alice"));
        dispatcher.dispatch(makeArray("SET", "user:2", "bob"));

        // Trigger SAVE
        RcpFrame saveRes = dispatcher.dispatch(makeArray("SAVE"));
        assertInstanceOf(RcpFrame.SimpleStringFrame.class, saveRes);
        assertEquals("OK", ((RcpFrame.SimpleStringFrame) saveRes).content());
        assertTrue(Files.exists(snapshotPath));

        // Restore into new engine
        RCacheStorageEngine restoredEngine = new RCacheStorageEngine(false);
        int restoredCount = snapshotManager.restoreSnapshot(restoredEngine);
        assertEquals(2, restoredCount);
        assertEquals("alice", new String(restoredEngine.get("user:1"), StandardCharsets.UTF_8));
        assertEquals("bob", new String(restoredEngine.get("user:2"), StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Combined Snapshot + AOF recovery: base snapshot followed by incremental AOF mutations")
    void testCombinedSnapshotAndAofRecovery() throws IOException {
        RCacheStorageEngine engine = new RCacheStorageEngine(false);
        SnapshotManager snapshotManager = new SnapshotManager(snapshotPath);

        // Initial state before snapshot
        engine.set("keyA", "valA".getBytes(StandardCharsets.UTF_8), -1);
        snapshotManager.saveSnapshot(engine);

        // Subsequent mutations go to AOF
        try (AofManager aof = new AofManager(aofPath, FsyncMode.ALWAYS)) {
            CommandDispatcher dispatcher = new CommandDispatcher(engine, aof, snapshotManager);
            dispatcher.dispatch(makeArray("SET", "keyB", "valB"));
            dispatcher.dispatch(makeArray("INCRBY", "score", "50"));
        }

        // Recover both
        RCacheStorageEngine finalEngine = new RCacheStorageEngine(false);
        CommandDispatcher recoveryDispatcher = new CommandDispatcher(finalEngine);
        RecoveryEngine recovery = new RecoveryEngine(snapshotManager, aofPath);
        int totalRecovered = recovery.recover(finalEngine, recoveryDispatcher);

        assertTrue(totalRecovered >= 3);
        assertEquals("valA", new String(finalEngine.get("keyA"), StandardCharsets.UTF_8));
        assertEquals("valB", new String(finalEngine.get("keyB"), StandardCharsets.UTF_8));
        assertEquals("50", new String(finalEngine.get("score"), StandardCharsets.UTF_8));
    }

    private RcpFrame makeArray(String... parts) {
        List<RcpFrame> frames = new java.util.ArrayList<>();
        for (String p : parts) {
            frames.add(new RcpFrame.BulkStringFrame(p.getBytes(StandardCharsets.UTF_8)));
        }
        return new RcpFrame.ArrayFrame(frames);
    }
}
