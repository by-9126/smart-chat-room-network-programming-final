package com.smartchat.transport.tcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.smartchat.config.Config;
import com.smartchat.core.BroadcastManager;
import com.smartchat.core.ChatService;
import com.smartchat.core.SessionRegistry;
import com.smartchat.dao.ConnectionFactory;
import com.smartchat.dao.MessageDao;
import com.smartchat.dao.RoomDao;
import com.smartchat.dao.UserDao;
import com.smartchat.security.PasswordHasher;
import com.smartchat.protocol.Envelope;
import com.smartchat.protocol.ErrorCodes;
import com.smartchat.protocol.FrameReader;
import com.smartchat.protocol.JsonCodec;
import com.smartchat.protocol.MessageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.sql.SQLException;

/** T01/T02(phần TCP)/T08 (không cần MySQL): server thật trên loopback, cổng do hệ điều hành chọn. */
class TcpServerTest {

    /** Client thử nghiệm: gửi byte thô, đọc frame với timeout. */
    static final class TestClient implements AutoCloseable {
        static final String PASSWORD = "password123";
        final Socket socket;
        final FrameReader reader;
        final OutputStream out;
        int seq = 0;

        TestClient(int port) throws IOException {
            socket = new Socket(InetAddress.getLoopbackAddress(), port);
            socket.setSoTimeout(3000);
            reader = new FrameReader(socket.getInputStream(), 1024 * 1024);
            out = socket.getOutputStream();
        }

        void sendRaw(String s) throws IOException {
            out.write(s.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        String send(MessageType type, Long roomId, JsonObject payload) throws IOException {
            String id = "r" + (++seq);
            sendRaw(JsonCodec.encode(Envelope.request(type, id, roomId, payload)) + "\n");
            return id;
        }

        Envelope next() throws Exception {
            String frame = reader.readFrame();
            assertNotNull(frame, "server đóng kết nối ngoài dự kiến");
            return JsonCodec.decodeAny(frame);
        }

        /** Đọc cho tới khi gặp gói có type mong muốn. */
        Envelope waitFor(MessageType type) throws Exception {
            for (int i = 0; i < 20; i++) {
                Envelope e = next();
                if (e.type() == type) {
                    return e;
                }
            }
            throw new AssertionError("không thấy gói " + type);
        }

        Envelope auth(String user) throws Exception {
            JsonObject p = new JsonObject();
            p.addProperty("username", user);
            p.addProperty("password", PASSWORD);
            send(MessageType.REGISTER, null, p);
            Envelope registered = next();
            if (registered.type() != MessageType.ACK && !registered.payloadString("code").equals(ErrorCodes.USERNAME_EXISTS)) {
                throw new AssertionError("register failed: " + registered.payload());
            }
            send(MessageType.AUTH, null, p);
            Envelope authenticated = next();
            if (authenticated.type() == MessageType.ACK) {
                send(MessageType.JOIN_ROOM, 1L, new JsonObject());
                Envelope joined = next();
                if (joined.type() != MessageType.ACK) throw new AssertionError("join failed: " + joined.payload());
            }
            return authenticated;
        }

        void chat(long roomId, String content) throws IOException {
            JsonObject p = new JsonObject();
            p.addProperty("content", content);
            send(MessageType.CHAT, roomId, p);
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private TcpServer server;
    private ChatService chat;

    private TcpServer startServer(int maxConnections, boolean fakeAuth) throws IOException {
        Config cfg = Config.of(Map.of("TCP_PORT", "0", "TCP_MAX_CONNECTIONS", String.valueOf(maxConnections)));
        UserDao users = new UserDao(null) {
            private final Map<String, User> records = new ConcurrentHashMap<>();
            private final AtomicLong ids = new AtomicLong();
            @Override public long create(String username, String passwordHash) throws SQLException, DuplicateUsernameException {
                if (records.containsKey(username)) throw new DuplicateUsernameException(username);
                long id = ids.incrementAndGet();
                User user = new User(id, username, passwordHash, Instant.now());
                if (records.putIfAbsent(username, user) != null) throw new DuplicateUsernameException(username);
                return id;
            }
            @Override public Optional<User> findByUsername(String username) { return Optional.ofNullable(records.get(username)); }
        };
        // Test-only DAO doubles keep transport tests independent from MySQL.
        RoomDao rooms = new RoomDao(null) {
            private final Map<Long, java.util.Set<Long>> members = new ConcurrentHashMap<>();
            @Override public boolean exists(long roomId) { return roomId == 1; }
            @Override public void join(long roomId, long userId) { members.computeIfAbsent(roomId, k -> ConcurrentHashMap.newKeySet()).add(userId); }
            @Override public boolean leave(long roomId, long userId) { return members.getOrDefault(roomId, java.util.Set.of()).remove(userId); }
            @Override public boolean isMember(long roomId, long userId) { return members.getOrDefault(roomId, java.util.Set.of()).contains(userId); }
            @Override public long createWithOwner(String name, long userId) { join(1, userId); return 1; }
        };
        MessageDao messages = new MessageDao(null) {
            private final AtomicLong ids = new AtomicLong();
            @Override public long insert(NewMessage message) { return ids.incrementAndGet(); }
        };
        chat = new ChatService(new SessionRegistry(), new BroadcastManager(), users, rooms, messages, 4, 100, 100,
                java.time.Duration.ofMinutes(5));
        server = new TcpServer(cfg, chat);
        server.start();
        return server;
    }

    @BeforeEach
    void setUp() throws IOException {
        startServer(50, true);
    }

    @AfterEach
    void tearDown() {
        server.stop();
    }

    private void awaitActive(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + 3_000_000_000L;
        while (server.activeConnections() != expected && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(expected, server.activeConnections());
    }

    @Test
    void twoClientsChatBothWaysWithServerDerivedSender() throws Exception {
        try (TestClient a = new TestClient(server.port()); TestClient b = new TestClient(server.port())) {
            assertEquals(MessageType.ACK, a.auth("alice").type());
            assertEquals(MessageType.ACK, b.auth("bob").type());

            String content = "Xin chào Bob! \"ngoặc kép\" 😀";
            a.chat(1, content);
            Envelope ackA = a.waitFor(MessageType.ACK);
            assertNotNull(ackA.payload().get("messageId"));
            Envelope toB = b.waitFor(MessageType.MESSAGE);
            assertEquals("alice", toB.payloadString("senderName"));
            assertEquals(content, toB.payloadString("content"));
            assertEquals(content, a.waitFor(MessageType.MESSAGE).payloadString("content")); // người gửi cũng nhận event

            b.chat(1, "Chào Alice");
            assertEquals("bob", a.waitFor(MessageType.MESSAGE).payloadString("senderName"));
        }
    }

    @Test
    void clientCannotSpoofSender() throws Exception {
        try (TestClient a = new TestClient(server.port()); TestClient b = new TestClient(server.port())) {
            a.auth("alice");
            b.auth("bob");
            a.sendRaw("{\"v\":1,\"type\":\"CHAT\",\"requestId\":\"x\",\"roomId\":1,"
                    + "\"payload\":{\"content\":\"hi\",\"senderName\":\"admin\",\"senderId\":999}}\n");
            Envelope m = b.waitFor(MessageType.MESSAGE);
            assertEquals("alice", m.payloadString("senderName"));
        }
    }

    @Test
    void chatBeforeAuthIsRejectedButPingWorks() throws Exception {
        try (TestClient c = new TestClient(server.port())) {
            c.send(MessageType.PING, null, new JsonObject());
            assertEquals(MessageType.PONG, c.next().type());
            c.chat(1, "lén vào");
            Envelope err = c.next();
            assertEquals(MessageType.ERROR, err.type());
            assertEquals(ErrorCodes.AUTH_REQUIRED, err.payloadString("code"));
        }
    }

    @Test
    void messagesFromOtherRoomAreNotDelivered() throws Exception {
        try (TestClient a = new TestClient(server.port()); TestClient b = new TestClient(server.port())) {
            a.auth("alice");
            b.auth("bob");
            b.send(MessageType.LEAVE_ROOM, 1L, new JsonObject());
            b.waitFor(MessageType.ACK);
            a.chat(1, "bob không được thấy tin này");
            a.waitFor(MessageType.MESSAGE);
            b.send(MessageType.PING, null, new JsonObject());
            assertEquals(MessageType.PONG, b.next().type()); // gói kế tiếp b nhận là PONG, không phải MESSAGE
            b.chat(1, "bob đã rời phòng");
            assertEquals(ErrorCodes.NOT_ROOM_MEMBER, b.waitFor(MessageType.ERROR).payloadString("code"));
        }
    }

    @Test
    void malformedJsonGetsErrorAndConnectionSurvives() throws Exception {
        try (TestClient c = new TestClient(server.port())) {
            c.sendRaw("{day khong phai json\n");
            Envelope e = c.next();
            assertEquals(ErrorCodes.INVALID_JSON, e.payloadString("code"));
            c.sendRaw("{\"v\":1,\"type\":\"PING\"}\n"); // thiếu requestId
            assertEquals(ErrorCodes.INVALID_REQUEST, c.next().payloadString("code"));
            c.send(MessageType.PING, null, new JsonObject());
            assertEquals(MessageType.PONG, c.next().type());
        }
    }

    @Test
    void coalescedAndSplitRequestsOnTheWire() throws Exception {
        try (TestClient c = new TestClient(server.port())) {
            String ping1 = JsonCodec.encode(Envelope.request(MessageType.PING, "p1", null, null));
            String ping2 = JsonCodec.encode(Envelope.request(MessageType.PING, "p2", null, null));
            c.sendRaw(ping1 + "\n" + ping2 + "\n"); // hai frame trong một lần ghi
            assertEquals("p1", c.next().requestId());
            assertEquals("p2", c.next().requestId());

            String ping3 = JsonCodec.encode(Envelope.request(MessageType.PING, "p3", null, null)) + "\n";
            c.sendRaw(ping3.substring(0, 10));
            Thread.sleep(100);
            c.sendRaw(ping3.substring(10));
            assertEquals("p3", c.next().requestId());
        }
    }

    @Test
    void oversizeFrameGetsErrorAndConnectionIsClosed() throws Exception {
        try (TestClient c = new TestClient(server.port())) {
            c.sendRaw("x".repeat(FrameReader.MAX_FRAME_BYTES + 100)); // không có LF
            Envelope e = c.next();
            assertEquals(ErrorCodes.FRAME_TOO_LARGE, e.payloadString("code"));
            // sau đó server phải đóng kết nối
            assertNull(c.reader.readFrame());
        }
        awaitActive(0);
    }

    @Test
    void abruptDisconnectCleansUpConnectionAndSubscription() throws Exception {
        try (TestClient watcher = new TestClient(server.port())) {
            watcher.auth("watcher");
            TestClient dropper = new TestClient(server.port());
            dropper.auth("dropper");
            awaitActive(2);
            dropper.socket.setSoLinger(true, 0); // gửi RST thay vì FIN: ngắt đột ngột
            dropper.close();
            awaitActive(1);

            // server vẫn chạy bình thường và broadcast không lỗi sau khi có client rớt
            watcher.chat(1, "vẫn sống");
            assertEquals("vẫn sống", watcher.waitFor(MessageType.MESSAGE).payloadString("content"));
        }
        awaitActive(0);
    }

    @Test
    void connectionsBeyondLimitAreRejectedWithServerBusy() throws Exception {
        server.stop();
        startServer(2, true);
        try (TestClient a = new TestClient(server.port()); TestClient b = new TestClient(server.port())) {
            a.auth("alice");
            b.auth("bob");
            awaitActive(2);
            try (TestClient c = new TestClient(server.port())) {
                Envelope e = c.next();
                assertEquals(ErrorCodes.SERVER_BUSY, e.payloadString("code"));
                assertNull(c.reader.readFrame()); // bị đóng
            }
            assertEquals(2, server.activeConnections());
        }
        awaitActive(0);
        // sau khi có chỗ trống, kết nối mới được nhận lại
        try (TestClient d = new TestClient(server.port())) {
            assertEquals(MessageType.ACK, d.auth("dave").type());
        }
    }

    @Test
    void slowClientOutboundQueueIsBoundedAndDisconnects() throws Exception {
        AtomicBoolean cleanedUp = new AtomicBoolean();
        ChatService service = new ChatService(new SessionRegistry(), new com.smartchat.core.BroadcastManager(),
                new UserDao(null), new RoomDao(null), new MessageDao(null), 4, 100, 100,
                java.time.Duration.ofMinutes(5));
        try {
            TcpClientHandler slow = new TcpClientHandler(new Socket(), service, () -> cleanedUp.set(true));
            Envelope response = Envelope.response(MessageType.PONG, "slow", null, new JsonObject());
            for (int i = 0; i < TcpClientHandler.OUTBOUND_QUEUE_CAPACITY; i++) {
                assertTrue(slow.send(response));
            }
            assertFalse(slow.send(response), "queue overflow must reject and close the slow client");
            assertTrue(cleanedUp.get(), "closing a slow client must release its server connection slot");
            assertFalse(slow.send(response), "a closed connection cannot accept more events");
        } finally {
            service.close();
        }
    }

    @Test
    void realAuthRejectsInvalidCredentials() throws Exception {
        server.stop();
        startServer(50, false);
        try (TestClient c = new TestClient(server.port())) {
            JsonObject payload = new JsonObject(); payload.addProperty("username", "alice"); payload.addProperty("password", "wrong-password");
            c.send(MessageType.AUTH, null, payload);
            Envelope e = c.next();
            assertEquals(MessageType.ERROR, e.type());
            assertEquals(ErrorCodes.AUTH_FAILED, e.payloadString("code"));
            c.chat(1, "x");
            assertEquals(ErrorCodes.AUTH_REQUIRED, c.next().payloadString("code"));
        }
    }

    @Test
    void manyConcurrentClientsAllReceiveBroadcast() throws Exception {
        int n = 20;
        TestClient[] clients = new TestClient[n];
        try {
            for (int i = 0; i < n; i++) {
                clients[i] = new TestClient(server.port());
                assertEquals(MessageType.ACK, clients[i].auth("user" + i).type());
            }
            clients[0].chat(1, "gửi tới tất cả");
            for (int i = 0; i < n; i++) {
                assertEquals("gửi tới tất cả", clients[i].waitFor(MessageType.MESSAGE).payloadString("content"));
            }
        } finally {
            for (TestClient c : clients) {
                if (c != null) {
                    c.close();
                }
            }
        }
        awaitActive(0);
        assertTrue(true);
    }
}
