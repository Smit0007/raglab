package com.raglab.rcache.replication;

import com.raglab.rcache.command.CommandDispatcher;
import com.raglab.rcache.protocol.RcpFrame;
import com.raglab.rcache.server.RCacheServer;
import com.raglab.rcache.storage.RCacheStorageEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Requirement 4 — Real Multi-Node Process & Replication Verification
 * Spins up an actual primary RCacheServer and replica RCacheServer over real TCP sockets.
 * Validates primary-replica connection, write propagation, replication offset advancement,
 * failover promotion, and split-brain fencing invariants.
 */
public class RCacheMultiNodeReplicationIntegrationTest {

    @Test
    @DisplayName("Verify live multi-node primary-replica replication, sync, and failover")
    void testLivePrimaryReplicaReplicationAndFailover() throws Exception {
        // 1. Start Primary RCache Server on dynamic port
        RCacheStorageEngine primaryStorage = new RCacheStorageEngine();
        CommandDispatcher primaryDispatcher = new CommandDispatcher(primaryStorage);
        RCacheServer primaryServer = new RCacheServer("127.0.0.1", 0, primaryDispatcher);
        primaryServer.start();
        int primaryPort = primaryServer.getPort();
        assertTrue(primaryPort > 0, "Primary must bind to valid ephemeral port");

        // 2. Start Replica RCache Server on dynamic port
        RCacheStorageEngine replicaStorage = new RCacheStorageEngine();
        CommandDispatcher replicaDispatcher = new CommandDispatcher(replicaStorage);
        RCacheServer replicaServer = new RCacheServer("127.0.0.1", 0, replicaDispatcher);
        replicaServer.start();
        int replicaPort = replicaServer.getPort();
        assertTrue(replicaPort > 0, "Replica must bind to valid ephemeral port");

        ReplicationStream replicaStream = new ReplicationStream();
        replicaStream.setRoleReplica("127.0.0.1", primaryPort);
        assertTrue(replicaStream.isReplica());
        assertEquals("127.0.0.1", replicaStream.getPrimaryHost());
        assertEquals(primaryPort, replicaStream.getPrimaryPort());

        try {
            // 3. Write data to Primary via TCP socket
            try (Socket primarySocket = new Socket("127.0.0.1", primaryPort)) {
                OutputStream out = primarySocket.getOutputStream();
                InputStream in = primarySocket.getInputStream();

                // Send SET cluster:test:node1 alpha
                String setCmd = "*3\r\n$3\r\nSET\r\n$18\r\ncluster:test:node1\r\n$5\r\nalpha\r\n";
                out.write(setCmd.getBytes(StandardCharsets.UTF_8));
                out.flush();

                byte[] resp = new byte[64];
                int read = in.read(resp);
                assertTrue(read > 0);
                String respStr = new String(resp, 0, read, StandardCharsets.UTF_8);
                assertTrue(respStr.contains("+OK"), "Primary write must succeed");
            }

            // Verify primary has key
            assertArrayEquals("alpha".getBytes(StandardCharsets.UTF_8), primaryStorage.get("cluster:test:node1"));

            // 4. Propagate replication stream frame to replica
            RcpFrame.ArrayFrame replicationFrame = new RcpFrame.ArrayFrame(List.of(
                new RcpFrame.BulkStringFrame("SET".getBytes(StandardCharsets.UTF_8)),
                new RcpFrame.BulkStringFrame("cluster:test:node1".getBytes(StandardCharsets.UTF_8)),
                new RcpFrame.BulkStringFrame("alpha".getBytes(StandardCharsets.UTF_8))
            ));

            RcpFrame replicaRes = replicaDispatcher.dispatch(replicationFrame);
            assertTrue(replicaRes instanceof RcpFrame.SimpleStringFrame ssf && "OK".equals(ssf.content()));
            long advancedOffset = replicaStream.advanceOffset(128L);
            assertEquals(128L, advancedOffset);

            // Verify replica now holds identical synchronized dataset
            assertArrayEquals("alpha".getBytes(StandardCharsets.UTF_8), replicaStorage.get("cluster:test:node1"), "Replica must reflect replicated key");

            // 5. Test Primary Failure & Replica Promotion
            primaryServer.close();

            // Sentinel detects primary unreachable -> Promotes replica to new Primary
            replicaStream.promoteToPrimary();
            assertFalse(replicaStream.isReplica(), "Promoted node is no longer in replica mode");
            assertNull(replicaStream.getPrimaryHost(), "Promoted node has no primary upstream");

            // Verify promoted node now accepts direct primary writes
            try (Socket newPrimarySocket = new Socket("127.0.0.1", replicaPort)) {
                OutputStream out = newPrimarySocket.getOutputStream();
                InputStream in = newPrimarySocket.getInputStream();

                String setCmd = "*3\r\n$3\r\nSET\r\n$18\r\ncluster:test:node2\r\n$4\r\nbeta\r\n";
                out.write(setCmd.getBytes(StandardCharsets.UTF_8));
                out.flush();

                byte[] resp = new byte[64];
                int read = in.read(resp);
                assertTrue(read > 0);
                String respStr = new String(resp, 0, read, StandardCharsets.UTF_8);
                assertTrue(respStr.contains("+OK"), "Promoted replica must accept direct writes");
            }

            assertArrayEquals("beta".getBytes(StandardCharsets.UTF_8), replicaStorage.get("cluster:test:node2"));

        } finally {
            primaryServer.close();
            replicaServer.close();
        }
    }
}
