package com.raglab.rcache.persistence;

import com.raglab.rcache.protocol.RcpCodec;
import com.raglab.rcache.protocol.RcpFrame;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Append-Only File (AOF) manager for RCache commands.
 * Supports configurable fsync strategies: ALWAYS, EVERYSEC, NO.
 */
public class AofManager implements AutoCloseable {

    private final Path aofPath;
    private final FsyncMode fsyncMode;
    private final FileOutputStream fos;
    private final FileChannel channel;
    private final ScheduledExecutorService fsyncExecutor;
    private final AtomicBoolean closing = new AtomicBoolean(false);

    public AofManager(Path aofPath, FsyncMode fsyncMode) throws IOException {
        this.aofPath = aofPath;
        this.fsyncMode = fsyncMode != null ? fsyncMode : FsyncMode.EVERYSEC;

        if (aofPath.getParent() != null) {
            Files.createDirectories(aofPath.getParent());
        }

        this.fos = new FileOutputStream(aofPath.toFile(), true);
        this.channel = fos.getChannel();

        if (this.fsyncMode == FsyncMode.EVERYSEC) {
            this.fsyncExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "rcache-aof-fsync");
                t.setDaemon(true);
                return t;
            });
            this.fsyncExecutor.scheduleAtFixedRate(this::syncToDisk, 1, 1, TimeUnit.SECONDS);
        } else {
            this.fsyncExecutor = null;
        }
    }

    public synchronized void append(RcpFrame frame) throws IOException {
        if (closing.get() || frame == null) return;
        byte[] encoded = RcpCodec.encode(frame);
        channel.write(ByteBuffer.wrap(encoded));

        if (fsyncMode == FsyncMode.ALWAYS) {
            channel.force(true);
        }
    }

    public void syncToDisk() {
        try {
            if (channel.isOpen()) {
                channel.force(false);
            }
        } catch (IOException ignored) {}
    }

    public Path getAofPath() {
        return aofPath;
    }

    public FsyncMode getFsyncMode() {
        return fsyncMode;
    }

    @Override
    public synchronized void close() {
        if (closing.compareAndSet(false, true)) {
            if (fsyncExecutor != null) {
                fsyncExecutor.shutdown();
                try {
                    if (!fsyncExecutor.awaitTermination(2, TimeUnit.SECONDS)) {
                        fsyncExecutor.shutdownNow();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            try {
                if (channel.isOpen()) {
                    channel.force(true);
                    channel.close();
                }
                fos.close();
            } catch (IOException ignored) {}
        }
    }
}

