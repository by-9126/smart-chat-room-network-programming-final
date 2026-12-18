package com.smartchat.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonObject;
import com.smartchat.dao.MessageDao;
import com.smartchat.dao.RoomDao;
import com.smartchat.dao.UserDao;
import com.smartchat.protocol.Envelope;
import com.smartchat.protocol.ErrorCodes;
import com.smartchat.protocol.MessageType;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicReference;

class ChatServiceTest {
    private static final class MemoryConnection implements ClientConnection {
        private final AtomicReference<Envelope> last = new AtomicReference<>();
        public String id() { return "test-connection"; }
        public String remoteAddress() { return "127.0.0.1"; }
        public boolean send(Envelope envelope) { last.set(envelope); return true; }
        public void close() { }
    }

    @Test
    void databaseFailureReturnsDbUnavailableWithoutSuccessAck() {
        UserDao unavailableUsers = new UserDao(null) {
            @Override public long create(String username, String hash) throws SQLException { throw new SQLException("offline"); }
        };
        ChatService service = new ChatService(new SessionRegistry(), new BroadcastManager(), unavailableUsers,
                new RoomDao(null), new MessageDao(null), 4, 10, 10, java.time.Duration.ofMinutes(1));
        MemoryConnection connection = new MemoryConnection();
        JsonObject payload = new JsonObject(); payload.addProperty("username", "alice"); payload.addProperty("password", "password123");
        service.handle(connection, Envelope.request(MessageType.REGISTER, "r1", null, payload));
        assertEquals(MessageType.ERROR, connection.last.get().type());
        assertEquals(ErrorCodes.DB_UNAVAILABLE, connection.last.get().payloadString("code"));
    }

    @Test
    void repeatedAuthAttemptsAreRateLimitedByRemoteIp() {
        UserDao noUsers = new UserDao(null) {
            @Override public java.util.Optional<User> findByUsername(String username) { return java.util.Optional.empty(); }
        };
        ChatService service = new ChatService(new SessionRegistry(), new BroadcastManager(), noUsers,
                new RoomDao(null), new MessageDao(null), 4, 1, 10, java.time.Duration.ofMinutes(1));
        MemoryConnection connection = new MemoryConnection();
        JsonObject payload = new JsonObject(); payload.addProperty("username", "alice"); payload.addProperty("password", "wrong-password");
        service.handle(connection, Envelope.request(MessageType.AUTH, "r1", null, payload));
        assertEquals("AUTH_FAILED", connection.last.get().payloadString("code"));
        service.handle(connection, Envelope.request(MessageType.AUTH, "r2", null, payload));
        assertEquals("RATE_LIMITED", connection.last.get().payloadString("code"));
    }
}
