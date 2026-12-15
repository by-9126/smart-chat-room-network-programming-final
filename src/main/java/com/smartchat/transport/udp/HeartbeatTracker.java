package com.smartchat.transport.udp;

import com.google.gson.Gson;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Validates heartbeat datagrams and tracks monotonic sequence/timeout state per server instance. */
public final class HeartbeatTracker {
    public record Update(UdpHeartbeatSender.Heartbeat heartbeat, long sequenceGap) { }
    private final Map<String, State> states = new HashMap<>();
    private final Gson gson = new Gson();

    public synchronized Update accept(byte[] bytes, int length, long nowNanos) {
        if (length < 1 || length > 1200 || length > bytes.length) return null;
        try {
            String raw = new String(bytes, 0, length, StandardCharsets.UTF_8);
            UdpHeartbeatSender.Heartbeat heartbeat = gson.fromJson(raw, UdpHeartbeatSender.Heartbeat.class);
            if (heartbeat == null || heartbeat.v() != 1 || !"HEARTBEAT".equals(heartbeat.type())
                    || heartbeat.serverId() == null || heartbeat.serverId().isBlank() || heartbeat.seq() < 1
                    || heartbeat.onlineUsers() < 0 || heartbeat.connections() < 0 || heartbeat.activeRooms() < 0
                    || heartbeat.processedMessages() < 0 || heartbeat.blockedMessages() < 0) return null;
            Instant.parse(heartbeat.timestamp());
            State state = states.computeIfAbsent(heartbeat.serverId(), ignored -> new State());
            if (heartbeat.seq() <= state.sequence) return null;
            long gap = state.sequence == 0 ? 0 : Math.max(0, heartbeat.seq() - state.sequence - 1);
            state.sequence = heartbeat.seq();
            state.lastSeenNanos = nowNanos;
            state.unreachableReported = false;
            return new Update(heartbeat, gap);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Returns each newly expired server once; a later valid heartbeat rearms the alert. */
    public synchronized List<String> expired(long nowNanos, long timeoutNanos) {
        List<String> expired = new ArrayList<>();
        states.forEach((id, state) -> {
            if (state.lastSeenNanos != 0 && !state.unreachableReported
                    && nowNanos - state.lastSeenNanos >= timeoutNanos) {
                state.unreachableReported = true;
                expired.add(id);
            }
        });
        return expired;
    }

    public synchronized long lastSequence(String serverId) {
        State state = states.get(serverId); return state == null ? 0 : state.sequence;
    }

    private static final class State {
        long sequence;
        long lastSeenNanos;
        boolean unreachableReported;
    }
}
