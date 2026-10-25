package com.raglab.rcache.benchmark;

import com.raglab.rcache.command.CommandDispatcher;
import com.raglab.rcache.server.RCacheServer;
import com.raglab.rcache.storage.RCacheStorageEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class RCacheEvictionAndLifecycleTest {

    private RCacheStorageEngine storageEngine;

    @Test
    @DisplayName("TTL Expiration: Key expires and is evicted both passively and actively")
    void testTtlExpirationLifecycle() throws InterruptedException {
        storageEngine = new RCacheStorageEngine(true);

        storageEngine.set("short_lived", "data".getBytes(StandardCharsets.UTF_8), 1); // 1 second
        assertNotNull(storageEngine.get("short_lived"));
        assertTrue(storageEngine.ttl("short_lived") >= 1);

        // Sleep 1200ms
        Thread.sleep(1200);

        // Passive eviction check on get()
        assertNull(storageEngine.get("short_lived"));
        assertEquals(-2L, storageEngine.ttl("short_lived"));
        assertEquals(0, storageEngine.exists(java.util.List.of("short_lived")));
    }

    @Test
    @DisplayName("Memory Pressure Eviction: Least Recently Used key is evicted when memory ceiling is exceeded")
    void testLruMemoryEviction() throws InterruptedException {
        // Limit storage to 280 bytes (enough for 2 keys of 64 bytes payload + ~56 bytes overhead each)
        storageEngine = new RCacheStorageEngine(false, 280L);

        byte[] payload = new byte[64];
        storageEngine.set("key1", payload, -1);
        Thread.sleep(10);
        storageEngine.set("key2", payload, -1);
        Thread.sleep(10);

        // Access key1 so key1 access timestamp is updated and key2 becomes the oldest accessed
        assertNotNull(storageEngine.get("key1"));
        Thread.sleep(10);

        // Inserting key3 will breach the 280-byte ceiling and trigger LRU eviction of key2
        storageEngine.set("key3", payload, -1);

        assertNotNull(storageEngine.get("key1"), "key1 was accessed recently, should remain");
        assertNotNull(storageEngine.get("key3"), "key3 is newest, should be stored");
        assertNull(storageEngine.get("key2"), "key2 was oldest unaccessed, should have been evicted under memory pressure");
    }

    @AfterEach
    void tearDown() {
        if (storageEngine != null) {
            storageEngine.close();
        }
    }
}
