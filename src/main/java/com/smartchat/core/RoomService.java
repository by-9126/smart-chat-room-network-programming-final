package com.smartchat.core;

import com.smartchat.dao.RoomDao;

import java.sql.SQLException;

/** Room membership is durable in MySQL; subscriptions belong to live connections. */
public final class RoomService {
    private final RoomDao rooms;
    private final BroadcastManager broadcast;
    private final SessionRegistry sessions;

    public RoomService(RoomDao rooms, BroadcastManager broadcast, SessionRegistry sessions) {
        this.rooms = rooms;
        this.broadcast = broadcast;
        this.sessions = sessions;
    }

    public long create(String name, Session owner) throws SQLException {
        return rooms.createWithOwner(name, owner.userId());
    }

    public boolean join(long roomId, ClientConnection conn, Session session) throws SQLException {
        if (!rooms.exists(roomId)) return false;
        rooms.join(roomId, session.userId());
        broadcast.subscribe(roomId, conn);
        return true;
    }

    public boolean leave(long roomId, ClientConnection conn, Session session) throws SQLException {
        boolean existed = rooms.exists(roomId);
        if (!existed) return false;
        // LEAVE removes durable membership and every connection's subscription for this user.
        rooms.leave(roomId, session.userId());
        for (ClientConnection c : broadcast.subscribers(roomId)) {
            if (sessions.find(c).map(s -> s.userId() == session.userId()).orElse(false)) {
                broadcast.unsubscribe(roomId, c);
            }
        }
        broadcast.unsubscribe(roomId, conn);
        return true;
    }

    public boolean isMember(long roomId, long userId) throws SQLException {
        return rooms.isMember(roomId, userId);
    }
}
