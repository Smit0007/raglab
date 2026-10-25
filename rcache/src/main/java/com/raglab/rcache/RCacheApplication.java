package com.raglab.rcache;

import com.raglab.rcache.command.CommandDispatcher;
import com.raglab.rcache.config.RCacheConfig;
import com.raglab.rcache.persistence.AofManager;
import com.raglab.rcache.persistence.RecoveryEngine;
import com.raglab.rcache.persistence.SnapshotManager;
import com.raglab.rcache.server.RCacheServer;
import com.raglab.rcache.storage.RCacheStorageEngine;

import java.io.IOException;

/**
 * Main entry point for the standalone RCache Datastore server daemon.
 */
public class RCacheApplication {

    public static void main(String[] args) {
        RCacheConfig defaultConfig = RCacheConfig.defaultConfig();
        int port = defaultConfig.port();
        String host = defaultConfig.bindAddress();

        if (args.length > 0) {
            try {
                port = Integer.parseInt(args[0]);
            } catch (NumberFormatException ignored) {}
        }

        RCacheConfig config = new RCacheConfig(
            port,
            host,
            defaultConfig.maxConnections(),
            defaultConfig.persistenceEnabled(),
            defaultConfig.aofPath(),
            defaultConfig.snapshotPath(),
            defaultConfig.fsyncMode()
        );

        System.out.println("Starting RCache server daemon on port " + config.port() + " (persistence=" + config.persistenceEnabled() + ")...");

        RCacheStorageEngine storageEngine = new RCacheStorageEngine();
        AofManager aofManager = null;
        SnapshotManager snapshotManager = null;

        if (config.persistenceEnabled()) {
            try {
                aofManager = new AofManager(config.aofPath(), config.fsyncMode());
                snapshotManager = new SnapshotManager(config.snapshotPath());

                // Execute crash replay / startup recovery before accepting network traffic
                RecoveryEngine recovery = new RecoveryEngine(snapshotManager, config.aofPath());
                CommandDispatcher recoveryDispatcher = new CommandDispatcher(storageEngine);
                int restored = recovery.recover(storageEngine, recoveryDispatcher);
                System.out.println("RCache recovery complete: " + restored + " entries restored into storage engine.");
            } catch (IOException e) {
                System.err.println("Warning: Failed to initialize persistence managers: " + e.getMessage());
            }
        }

        CommandDispatcher dispatcher = new CommandDispatcher(storageEngine, aofManager, snapshotManager);
        RCacheServer server = new RCacheServer(config.bindAddress(), config.port(), dispatcher);

        final AofManager finalAof = aofManager;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("RCache server daemon shutting down...");
            server.close();
            if (finalAof != null) finalAof.close();
            storageEngine.close();
        }));

        try {
            server.start();
            System.out.println("RCache server daemon ready on " + config.bindAddress() + ":" + config.port());

            while (server.isRunning() && !Thread.currentThread().isInterrupted()) {
                Thread.sleep(1000);
            }
        } catch (IOException e) {
            System.err.println("RCache server startup error: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            server.close();
            if (finalAof != null) finalAof.close();
            storageEngine.close();
            System.out.println("RCache server stopped.");
        }
    }
}
