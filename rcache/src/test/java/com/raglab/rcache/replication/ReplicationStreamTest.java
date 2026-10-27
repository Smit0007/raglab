package com.raglab.rcache.replication;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReplicationStreamTest {

    @Test
    @DisplayName("Verify replication stream offset tracking and role promotion")
    void testReplicationStreamLifecycle() {
        ReplicationStream stream = new ReplicationStream();
        assertFalse(stream.isReplica());
        assertEquals(0L, stream.getOffset());

        // Configure replica
        stream.setRoleReplica("127.0.0.1", 6380);
        assertTrue(stream.isReplica());
        assertEquals("127.0.0.1", stream.getPrimaryHost());
        assertEquals(6380, stream.getPrimaryPort());

        // Advance offset
        long newOffset = stream.advanceOffset(1024L);
        assertEquals(1024L, newOffset);
        assertEquals(1024L, stream.getOffset());

        // Sentinel promotes replica to primary
        stream.promoteToPrimary();
        assertFalse(stream.isReplica());
        assertNull(stream.getPrimaryHost());
        assertEquals(1024L, stream.getOffset());
    }
}

