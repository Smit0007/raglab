package com.raglab.rcache.persistence;

import com.raglab.rcache.storage.CacheEntry;
import com.raglab.rcache.storage.RCacheStorageEngine;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;

/**
 * Snapshot manager for RCache point-in-time snapshots (dump.rcp).
 * Binary format:
 * [4-byte MAGIC: "RCP1"]
 * [4-byte entry count]
 * For each entry:
 *   [4-byte key length][key UTF-8]
 *   [8-byte expireAtMs] (-1 if persistent)
 *   [4-byte val length][val bytes]
 */
public class SnapshotManager {

    private static final byte[] MAGIC = new byte[] { 'R', 'C', 'P', '1' };
    private final Path snapshotPath;

    public SnapshotManager(Path snapshotPath) {
        this.snapshotPath = snapshotPath;
    }

    public synchronized void saveSnapshot(RCacheStorageEngine storageEngine) throws IOException {
        if (snapshotPath.getParent() != null) {
            Files.createDirectories(snapshotPath.getParent());
        }

        Path tempPath = Path.of(snapshotPath.toString() + ".tmp." + System.currentTimeMillis());
        Map<String, CacheEntry> entries = storageEngine.getSnapshotEntries();

        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tempPath.toFile())))) {
            dos.write(MAGIC);
            dos.writeInt(entries.size());

            for (Map.Entry<String, CacheEntry> entry : entries.entrySet()) {
                String key = entry.getKey();
                CacheEntry ce = entry.getValue();
                byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
                dos.writeInt(keyBytes.length);
                dos.write(keyBytes);

                dos.writeLong(ce.getExpireAtMs());

                byte[] data = ce.getData();
                if (data != null) {
                    dos.writeInt(data.length);
                    dos.write(data);
                } else {
                    dos.writeInt(0);
                }
            }
            dos.flush();
        }

        Files.move(tempPath, snapshotPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    public synchronized int restoreSnapshot(RCacheStorageEngine storageEngine) throws IOException {
        if (!Files.exists(snapshotPath)) {
            return 0;
        }

        long now = System.currentTimeMillis();
        int restoredCount = 0;

        try (DataInputStream dis = new DataInputStream(new BufferedInputStream(new FileInputStream(snapshotPath.toFile())))) {
            byte[] magic = new byte[4];
            dis.readFully(magic);
            if (magic[0] != MAGIC[0] || magic[1] != MAGIC[1] || magic[2] != MAGIC[2] || magic[3] != MAGIC[3]) {
                throw new IOException("Invalid snapshot magic header: " + new String(magic, StandardCharsets.US_ASCII));
            }

            int count = dis.readInt();
            for (int i = 0; i < count; i++) {
                int keyLen = dis.readInt();
                byte[] keyBytes = new byte[keyLen];
                dis.readFully(keyBytes);
                String key = new String(keyBytes, StandardCharsets.UTF_8);

                long expireAtMs = dis.readLong();

                int valLen = dis.readInt();
                byte[] valBytes = new byte[valLen];
                dis.readFully(valBytes);

                if (expireAtMs > 0 && expireAtMs <= now) {
                    // Already expired, skip
                    continue;
                }

                long ttlSeconds = expireAtMs > 0 ? Math.max(1, (expireAtMs - now) / 1000L) : -1L;
                storageEngine.set(key, valBytes, ttlSeconds);
                restoredCount++;
            }
        }

        return restoredCount;
    }

    public Path getSnapshotPath() {
        return snapshotPath;
    }
}

