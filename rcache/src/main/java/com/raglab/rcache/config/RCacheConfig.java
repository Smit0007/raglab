package com.raglab.rcache.config;

import com.raglab.rcache.persistence.FsyncMode;

import java.nio.file.Path;

/**
 * Configuration model for the RCache server including persistence settings.
 */
public record RCacheConfig(
        int port,
        String bindAddress,
        int maxConnections,
        boolean persistenceEnabled,
        Path aofPath,
        Path snapshotPath,
        FsyncMode fsyncMode
) {
    public static RCacheConfig defaultConfig() {
        int defaultPort = 6380;
        String envPort = System.getenv("RCACHE_PORT");
        if (envPort != null && !envPort.isBlank()) {
            try {
                defaultPort = Integer.parseInt(envPort.trim());
            } catch (NumberFormatException ignored) {}
        }
        String envHost = System.getenv("RCACHE_HOST");
        String bind = (envHost != null && !envHost.isBlank()) ? envHost.trim() : "0.0.0.0";

        boolean persistence = Boolean.parseBoolean(System.getenv().getOrDefault("RCACHE_PERSISTENCE_ENABLED", "true"));
        String aofEnv = System.getenv().getOrDefault("RCACHE_AOF_PATH", "data/rcache/appendonly.aof");
        String snapEnv = System.getenv().getOrDefault("RCACHE_SNAPSHOT_PATH", "data/rcache/dump.rcp");
        String fsyncEnv = System.getenv().getOrDefault("RCACHE_FSYNC", "EVERYSEC");

        FsyncMode fsyncMode = switch (fsyncEnv.toUpperCase()) {
            case "ALWAYS" -> FsyncMode.ALWAYS;
            case "NO" -> FsyncMode.NO;
            default -> FsyncMode.EVERYSEC;
        };

        return new RCacheConfig(
            defaultPort,
            bind,
            1024,
            persistence,
            Path.of(aofEnv),
            Path.of(snapEnv),
            fsyncMode
        );
    }
}
