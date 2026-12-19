package com.smartchat.transport.udp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

class HeartbeatTrackerTest {
    private static final String PACKET = "{\"v\":1,\"type\":\"HEARTBEAT\",\"serverId\":\"demo-1\","
            + "\"seq\":%d,\"timestamp\":\"2026-12-11T15:00:00Z\",\"onlineUsers\":2,"
            + "\"connections\":3,\"activeRooms\":1,\"processedMessages\":10,\"blockedMessages\":1}";

    @Test
    void acceptsIncreasingSequenceDetectsGapAndExpiresAfterTimeout() {
        HeartbeatTracker tracker = new HeartbeatTracker();
        var first = tracker.accept(packet(1), packet(1).length, 1_000_000_000L);
        assertEquals(0, first.sequenceGap());
        var third = tracker.accept(packet(3), packet(3).length, 2_000_000_000L);
        assertEquals(1, third.sequenceGap());
        assertNull(tracker.accept(packet(2), packet(2).length, 3_000_000_000L));
        long timeout = TimeUnit.SECONDS.toNanos(15);
        assertTrue(tracker.expired(16_999_999_999L, timeout).isEmpty());
        assertEquals(List.of("demo-1"), tracker.expired(17_000_000_000L, timeout));
        assertTrue(tracker.expired(18_000_000_000L, timeout).isEmpty());
        assertFalse(tracker.accept(packet(4), packet(4).length, 18_000_000_000L) == null);
        assertEquals(List.of("demo-1"), tracker.expired(33_000_000_000L, timeout));
    }

    @Test
    void rejectsMalformedOversizedAndNegativeCounterPackets() {
        HeartbeatTracker tracker = new HeartbeatTracker();
        byte[] malformed = "not json".getBytes(StandardCharsets.UTF_8);
        assertNull(tracker.accept(malformed, malformed.length, 1));
        byte[] oversized = new byte[1201];
        assertNull(tracker.accept(oversized, oversized.length, 1));
        byte[] badCount = PACKET.replace("\"connections\":3", "\"connections\":-3").formatted(1)
                .getBytes(StandardCharsets.UTF_8);
        assertNull(tracker.accept(badCount, badCount.length, 1));
    }

    private static byte[] packet(long seq) { return PACKET.formatted(seq).getBytes(StandardCharsets.UTF_8); }
}
