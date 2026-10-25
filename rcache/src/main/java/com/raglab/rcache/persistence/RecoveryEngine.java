package com.raglab.rcache.persistence;

import com.raglab.rcache.command.CommandDispatcher;
import com.raglab.rcache.protocol.RcpCodec;
import com.raglab.rcache.protocol.RcpFrame;
import com.raglab.rcache.storage.RCacheStorageEngine;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Handles crash replay and startup recovery by:
 * 1. Restoring base state from point-in-time snapshot (dump.rcp) if present.
 * 2. Replaying mutations from append-only file (appendonly.aof) if present.
 */
public class RecoveryEngine {

    private final SnapshotManager snapshotManager;
    private final Path aofPath;

    public RecoveryEngine(SnapshotManager snapshotManager, Path aofPath) {
        this.snapshotManager = snapshotManager;
        this.aofPath = aofPath;
    }

    public int recover(RCacheStorageEngine storageEngine, CommandDispatcher dispatcher) throws IOException {
        int restoredSnapshotCount = 0;
        int replayedAofCount = 0;

        // Step 1: Snapshot restore
        if (snapshotManager != null && Files.exists(snapshotManager.getSnapshotPath())) {
            restoredSnapshotCount = snapshotManager.restoreSnapshot(storageEngine);
        }

        // Step 2: AOF replay
        if (aofPath != null && Files.exists(aofPath)) {
            try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(aofPath.toFile()))) {
                byte[] allBytes = bis.readAllBytes();
                ByteBuffer buffer = ByteBuffer.wrap(allBytes);

                while (buffer.hasRemaining()) {
                    RcpFrame frame = RcpCodec.decode(buffer);
                    if (frame == null) {
                        break;
                    }
                    dispatcher.dispatch(frame);
                    replayedAofCount++;
                }
            }
        }

        return restoredSnapshotCount + replayedAofCount;
    }
}
