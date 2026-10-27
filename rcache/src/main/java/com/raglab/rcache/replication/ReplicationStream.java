package com.raglab.rcache.replication;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Tracks the replication stream state and byte offset for primary-replica synchronization.
 */
public class ReplicationStream {

    private final AtomicLong replicationOffset = new AtomicLong(0);
    private volatile String primaryHost;
    private volatile int primaryPort;
    private volatile boolean isReplica = false;

    public long getOffset() {
        return replicationOffset.get();
    }

    public long advanceOffset(long bytes) {
        return replicationOffset.addAndGet(bytes);
    }

    public void setRoleReplica(String host, int port) {
        this.primaryHost = host;
        this.primaryPort = port;
        this.isReplica = true;
    }

    public void promoteToPrimary() {
        this.isReplica = false;
        this.primaryHost = null;
        this.primaryPort = 0;
    }

    public boolean isReplica() {
        return isReplica;
    }

    public String getPrimaryHost() {
        return primaryHost;
    }

    public int getPrimaryPort() {
        return primaryPort;
    }
}

