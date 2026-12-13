package com.smartchat.core;

import com.smartchat.protocol.Envelope;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gửi event tới các kết nối đã subscribe đúng phòng. Subscription chỉ ở RAM, thuộc kết nối.
 * Broadcast lấy snapshot người nhận, không giữ lock khi gửi; lỗi của một client không ảnh hưởng client khác.
 */
public class BroadcastManager {

    private final Map<Long, Set<ClientConnection>> rooms = new ConcurrentHashMap<>();

    public void subscribe(long roomId, ClientConnection conn) {
        rooms.computeIfAbsent(roomId, k -> ConcurrentHashMap.newKeySet()).add(conn);
    }

    public void unsubscribe(long roomId, ClientConnection conn) {
        Set<ClientConnection> set = rooms.get(roomId);
        if (set != null) {
            set.remove(conn);
        }
    }

    /** Gỡ kết nối khỏi mọi phòng (khi disconnect). */
    public void unsubscribeAll(ClientConnection conn) {
        for (Set<ClientConnection> set : rooms.values()) {
            set.remove(conn);
        }
    }

    public boolean isSubscribed(long roomId, ClientConnection conn) {
        Set<ClientConnection> set = rooms.get(roomId);
        return set != null && set.contains(conn);
    }

    /** Snapshot of active connections in a room, safe to inspect without holding a lock. */
    public List<ClientConnection> subscribers(long roomId) {
        Set<ClientConnection> set = rooms.get(roomId);
        return set == null ? List.of() : new ArrayList<>(set);
    }

    public int activeRoomCount() {
        return (int) rooms.values().stream().filter(set -> !set.isEmpty()).count();
    }

    /** @return số kết nối nhận được (đã xếp hàng gửi). */
    public int broadcast(long roomId, Envelope event) {
        Set<ClientConnection> set = rooms.get(roomId);
        if (set == null) {
            return 0;
        }
        List<ClientConnection> snapshot = new ArrayList<>(set);
        int delivered = 0;
        for (ClientConnection c : snapshot) {
            try {
                if (c.send(event)) {
                    delivered++;
                }
            } catch (RuntimeException e) {
                // cô lập lỗi từng client
                System.err.println("[Broadcast] Lỗi gửi tới " + c.id() + ": " + e.getMessage());
            }
        }
        return delivered;
    }
}
