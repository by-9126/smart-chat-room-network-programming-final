package com.smartchat.core;

import java.util.Map;
import java.util.Optional;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Ánh xạ connectionId → Session. Chỉ kết nối đã xác thực mới có mặt ở đây. Thread-safe. */
public class SessionRegistry {

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    public void bind(ClientConnection conn, Session session) {
        sessions.put(conn.id(), session);
    }

    public Optional<Session> find(ClientConnection conn) {
        return Optional.ofNullable(sessions.get(conn.id()));
    }

    public void unbind(ClientConnection conn) {
        sessions.remove(conn.id());
    }

    public int authenticatedCount() {
        return sessions.size();
    }

    public int onlineUserCount() {
        return (int) sessions.values().stream().map(Session::userId).distinct().count();
    }

    public Map<Long, String> onlineUsers(long roomId, List<ClientConnection> connections) {
        Map<Long, String> users = new LinkedHashMap<>();
        for (ClientConnection connection : connections) {
            find(connection).ifPresent(session -> users.put(session.userId(), session.username()));
        }
        return users;
    }
}
