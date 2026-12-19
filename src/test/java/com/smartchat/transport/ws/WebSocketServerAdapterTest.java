package com.smartchat.transport.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.smartchat.config.Config;
import com.smartchat.ai.ModerationClient;
import com.smartchat.core.BroadcastManager;
import com.smartchat.core.ChatService;
import com.smartchat.core.SessionRegistry;
import com.smartchat.dao.ConnectionFactory;
import com.smartchat.dao.MessageDao;
import com.smartchat.dao.RoomDao;
import com.smartchat.dao.UserDao;
import com.smartchat.protocol.Envelope;
import com.smartchat.protocol.JsonCodec;
import com.smartchat.protocol.MessageType;
import com.smartchat.protocol.ProtocolException;
import com.smartchat.protocol.FrameReader;
import com.smartchat.transport.tcp.TcpServer;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

class WebSocketServerAdapterTest {
    @Test
    void websocketUsesSharedCoreForAuthRoomChatAndHistory() throws Exception {
        Config config = Config.of(Map.of("WS_PORT", "0", "WS_BIND", "127.0.0.1"));
        UserDao users = new UserDao((ConnectionFactory)null) {
            private final Map<String, User> stored = new java.util.concurrent.ConcurrentHashMap<>();
            private final AtomicLong ids = new AtomicLong();
            @Override public long create(String username, String hash) throws SQLException, DuplicateUsernameException {
                long id = ids.incrementAndGet();
                if (stored.putIfAbsent(username, new User(id, username, hash, Instant.now())) != null) throw new DuplicateUsernameException(username);
                return id;
            }
            @Override public Optional<User> findByUsername(String username) { return Optional.ofNullable(stored.get(username)); }
        };
        RoomDao rooms = new RoomDao((ConnectionFactory)null) {
            private boolean member;
            @Override public boolean exists(long roomId) { return roomId == 7; }
            @Override public void join(long roomId, long userId) { member = true; }
            @Override public boolean isMember(long roomId, long userId) { return member; }
            @Override public boolean leave(long roomId, long userId) { boolean had = member; member = false; return had; }
            @Override public long createWithOwner(String name, long userId) { member = true; return 7; }
        };
        MessageDao messages = new MessageDao((ConnectionFactory)null) {
            private final AtomicLong ids = new AtomicLong();
            @Override public long insert(NewMessage message) { return ids.incrementAndGet(); }
            @Override public HistoryPage history(long roomId, Long beforeId, int limit) { return new HistoryPage(java.util.List.of(), false, null); }
        };
        ChatService core = new ChatService(new SessionRegistry(), new BroadcastManager(), users, rooms, messages, 4, 100, 100,
                java.time.Duration.ofMinutes(5), config, text -> java.util.concurrent.CompletableFuture.completedFuture(
                        new ModerationClient.Result(false, 0.02, "test-model")));
        WebSocketServerAdapter adapter = new WebSocketServerAdapter(config, core);
        TcpServer tcp = new TcpServer(Config.of(Map.of("TCP_PORT", "0", "TCP_BIND", "127.0.0.1")), core);
        tcp.start();
        adapter.start();
        ArrayBlockingQueue<Envelope> responses = new ArrayBlockingQueue<>(16);
        WebSocketClient client = new WebSocketClient(URI.create("ws://127.0.0.1:" + adapter.port())) {
            @Override public void onOpen(ServerHandshake handshake) { }
            @Override public void onMessage(String message) {
                try { responses.offer(JsonCodec.decodeAny(message), 1, TimeUnit.SECONDS); }
                catch (ProtocolException | InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            @Override public void onClose(int code, String reason, boolean remote) { }
            @Override public void onError(Exception ex) { }
        };
        client.addHeader("Origin", "http://127.0.0.1:8080");
        try {
            assertTrue(client.connectBlocking(3, TimeUnit.SECONDS));
            send(client, MessageType.REGISTER, null, Map.of("username", "browser", "password", "password123"));
            assertEquals(MessageType.ACK, next(responses).type());
            send(client, MessageType.AUTH, null, Map.of("username", "browser", "password", "password123"));
            assertEquals(MessageType.ACK, next(responses).type());
            send(client, MessageType.CREATE_ROOM, null, Map.of("name", "Smoke"));
            assertEquals(MessageType.ACK, next(responses).type());
            try (Socket tcpClient = new Socket("127.0.0.1", tcp.port())) {
                tcpClient.setSoTimeout(3000);
                FrameReader reader = new FrameReader(tcpClient.getInputStream(), 16 * 1024);
                var writer = tcpClient.getOutputStream();
                sendTcp(writer, MessageType.REGISTER, null, Map.of("username", "cli", "password", "password123"));
                assertEquals(MessageType.ACK, readTcp(reader).type());
                sendTcp(writer, MessageType.AUTH, null, Map.of("username", "cli", "password", "password123"));
                assertEquals(MessageType.ACK, readTcp(reader).type());
                sendTcp(writer, MessageType.JOIN_ROOM, 7L, Map.of());
                assertEquals(MessageType.ACK, readTcp(reader).type());
            send(client, MessageType.CHAT, 7L, Map.of("content", "Hello from WS"));
            assertEquals(MessageType.ACK, next(responses).type());
            assertEquals(MessageType.MESSAGE, next(responses).type());
                assertEquals(MessageType.MESSAGE, readTcp(reader).type());
                sendTcp(writer, MessageType.CHAT, 7L, Map.of("content", "Hello from CLI"));
                assertEquals(MessageType.ACK, readTcp(reader).type());
                assertEquals(MessageType.MESSAGE, readTcp(reader).type());
                Envelope crossTransport = next(responses);
                assertEquals(MessageType.MESSAGE, crossTransport.type());
                assertEquals("Hello from CLI", crossTransport.payloadString("content"));
            }
            send(client, MessageType.HISTORY, 7L, Map.of("limit", 30));
            assertEquals(MessageType.HISTORY, next(responses).type());
        } finally {
            client.closeBlocking();
            adapter.stop(1000);
            tcp.stop();
            core.close();
        }
    }

    private static void send(WebSocketClient client, MessageType type, Long roomId, Map<String, Object> values) {
        com.google.gson.JsonObject payload = new com.google.gson.JsonObject();
        values.forEach((key, value) -> payload.addProperty(key, String.valueOf(value)));
        client.send(JsonCodec.encode(Envelope.request(type, java.util.UUID.randomUUID().toString(), roomId, payload)));
    }
    private static Envelope next(ArrayBlockingQueue<Envelope> queue) throws Exception {
        Envelope result = queue.poll(3, TimeUnit.SECONDS);
        if (result == null) throw new AssertionError("No WebSocket response received");
        return result;
    }
    private static void sendTcp(java.io.OutputStream out, MessageType type, Long roomId, Map<String, Object> values) throws Exception {
        com.google.gson.JsonObject payload = new com.google.gson.JsonObject();
        values.forEach((key, value) -> payload.addProperty(key, String.valueOf(value)));
        Envelope request = Envelope.request(type, java.util.UUID.randomUUID().toString(), roomId, payload);
        out.write((JsonCodec.encode(request) + "\n").getBytes(StandardCharsets.UTF_8)); out.flush();
    }
    private static Envelope readTcp(FrameReader reader) throws Exception {
        String frame = reader.readFrame(); if (frame == null) throw new AssertionError("TCP closed early");
        return JsonCodec.decodeAny(frame);
    }
}
