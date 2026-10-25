package com.raglab.rcache.protocol;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RcpIncrementalProtocolTest {

    @Test
    @DisplayName("Partial Reads: Frame decodes correctly when bytes arrive across fragmented chunks")
    void testPartialFrameReads() {
        byte[] completeFrameBytes = "$11\r\nhello world\r\n".getBytes(StandardCharsets.UTF_8);

        // Feed buffer in 3 partial chunks: [5 bytes], [5 bytes], [rest]
        ByteBuffer buffer = ByteBuffer.allocate(64);

        // Chunk 1: "$11\r"
        buffer.put(completeFrameBytes, 0, 4);
        ByteBuffer view1 = buffer.duplicate();
        view1.flip();
        assertNull(RcpCodec.decode(view1), "Incomplete frame should return null");

        // Chunk 2: "\nhell"
        buffer.put(completeFrameBytes, 4, 5);
        ByteBuffer view2 = buffer.duplicate();
        view2.flip();
        assertNull(RcpCodec.decode(view2), "Incomplete bulk string should return null");

        // Chunk 3: "o world\r\n" (complete remaining)
        buffer.put(completeFrameBytes, 9, completeFrameBytes.length - 9);
        ByteBuffer view3 = buffer.duplicate();
        view3.flip();
        RcpFrame frame = RcpCodec.decode(view3);

        assertNotNull(frame, "Complete frame should be decoded once all bytes are present");
        assertInstanceOf(RcpFrame.BulkStringFrame.class, frame);
        assertEquals("hello world", ((RcpFrame.BulkStringFrame) frame).asUtf8String());
    }

    @Test
    @DisplayName("Multiple Frames in Single Buffer: Correctly consumes first frame and leaves remainder intact for subsequent frame")
    void testMultipleFramesInSingleBuffer() {
        byte[] doubleFrame = "+OK\r\n:42\r\n".getBytes(StandardCharsets.UTF_8);
        ByteBuffer buffer = ByteBuffer.wrap(doubleFrame);

        // Decode first frame (+OK\r\n)
        RcpFrame frame1 = RcpCodec.decode(buffer);
        assertNotNull(frame1);
        assertInstanceOf(RcpFrame.SimpleStringFrame.class, frame1);
        assertEquals("OK", ((RcpFrame.SimpleStringFrame) frame1).content());

        // Decode second frame (:42\r\n) from the advanced buffer
        RcpFrame frame2 = RcpCodec.decode(buffer);
        assertNotNull(frame2);
        assertInstanceOf(RcpFrame.IntegerFrame.class, frame2);
        assertEquals(42L, ((RcpFrame.IntegerFrame) frame2).value());

        // Buffer should now be exhausted
        assertFalse(buffer.hasRemaining());
    }

    @Test
    @DisplayName("Malformed Frames: Throws IllegalArgumentException on invalid syntax or missing CRLF")
    void testMalformedFrames() {
        // Missing trailing LF in bulk string
        byte[] malformed = "$4\r\ntest\rX".getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.wrap(malformed);
        assertThrows(IllegalArgumentException.class, () -> RcpCodec.decode(buf));

        // Invalid integer format
        byte[] invalidInt = ":not_a_number\r\n".getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf2 = ByteBuffer.wrap(invalidInt);
        assertThrows(IllegalArgumentException.class, () -> RcpCodec.decode(buf2));

        // Unknown prefix byte
        byte[] unknownPrefix = "?unknown\r\n".getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf3 = ByteBuffer.wrap(unknownPrefix);
        assertThrows(IllegalArgumentException.class, () -> RcpCodec.decode(buf3));
    }
}

