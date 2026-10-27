package com.raglab.rcache.cluster;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VirtualSlotRouterTest {

    @Test
    @DisplayName("Verify CRC16 virtual slot calculation maps keys within [0, 16383]")
    void testVirtualSlotBounds() {
        for (int i = 0; i < 500; i++) {
            String key = "tenant:" + i + ":doc:" + (i * 3);
            int slot = VirtualSlotRouter.getSlot(key);
            assertTrue(slot >= 0 && slot < VirtualSlotRouter.TOTAL_SLOTS);
        }
    }

    @Test
    @DisplayName("Verify hash tags route multi-key operations to the same slot")
    void testHashTagsCoLocation() {
        int slot1 = VirtualSlotRouter.getSlot("{tenant-alpha}:doc:1");
        int slot2 = VirtualSlotRouter.getSlot("{tenant-alpha}:metadata");
        int slot3 = VirtualSlotRouter.getSlot("{tenant-alpha}:cache_gen");

        assertEquals(slot1, slot2);
        assertEquals(slot2, slot3);
    }
}

