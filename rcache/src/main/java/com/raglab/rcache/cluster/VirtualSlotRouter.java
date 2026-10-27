package com.raglab.rcache.cluster;

import java.nio.charset.StandardCharsets;

/**
 * Implements CRC16 virtual hash slot partitioning across 16,384 slots for RCache clustering.
 */
public class VirtualSlotRouter {

    public static final int TOTAL_SLOTS = 16384;

    /**
     * Calculates the hash slot for a key, respecting hash tags {tag}.
     */
    public static int getSlot(String key) {
        if (key == null || key.isEmpty()) return 0;

        int start = key.indexOf('{');
        if (start != -1) {
            int end = key.indexOf('}', start + 1);
            if (end != -1 && end > start + 1) {
                key = key.substring(start + 1, end);
            }
        }

        byte[] bytes = key.getBytes(StandardCharsets.UTF_8);
        return crc16(bytes) % TOTAL_SLOTS;
    }

    /**
     * Standard CCITT CRC-16 polynomial 0x1021.
     */
    private static int crc16(byte[] bytes) {
        int crc = 0x0000;
        for (byte b : bytes) {
            crc ^= (b & 0xFF) << 8;
            for (int i = 0; i < 8; i++) {
                if ((crc & 0x8000) != 0) {
                    crc = (crc << 1) ^ 0x1021;
                } else {
                    crc = crc << 1;
                }
            }
        }
        return crc & 0xFFFF;
    }
}

