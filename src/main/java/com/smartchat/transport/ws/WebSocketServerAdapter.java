package com.smartchat.transport.ws;

import com.smartchat.config.Config;
import com.smartchat.core.ChatService;
import com.smartchat.core.ClientConnection;
import com.smartchat.protocol.Envelope;
import com.smartchat.protocol.ErrorCodes;
import com.smartchat.protocol.JsonCodec;
import com.smartchat.protocol.ProtocolException;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.handshake.ServerHandshakeBuilder;
import org.java_websocket.server.WebSocketServer;
import org.java_websocket.exceptions.InvalidDataException;
import org.java_websocket.drafts.Draft_6455;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Thin WebSocket transport adapter: frames are decoded then handed to the shared core. */
public final class WebSocketServerAdapter {
    private final Config config;
    private final ChatService chat;
    private final Set<WsConnection> connections = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean started = new AtomicBoolean();
    private WebSocketServer server;

    public WebSocketServerAdapter(Config config, ChatService chat) { this.config = config; this.chat = chat; }

    public void start() throws Exception {
        server = new WebSocketServer(new InetSocketAddress(InetAddress.getByName(config.wsBindAddress()), config.wsPort()),
                java.util.List.of(new Draft_6455(java.util.Collections.emptyList(), 16 * 1024))) {
            @Override public ServerHandshakeBuilder onWebsocketHandshakeReceivedAsServer(WebSocket conn, org.java_websocket.drafts.Draft draft, ClientHandshake request) throws InvalidDataException {
                String origin = request.getFieldValue("Origin");
                boolean allowed = Arrays.stream(config.wsAllowedOrigins().split(","))
                        .map(String::trim).anyMatch(s -> s.equals(origin));
                if (!allowed) throw new InvalidDataException(1008, "Origin not allowed");
                return super.onWebsocketHandshakeReceivedAsServer(conn, draft, request);
            }
            @Override public void onOpen(WebSocket socket, ClientHandshake handshake) {
                WsConnection c = new WsConnection(socket); connections.add(c);
            }
            @Override public void onMessage(WebSocket socket, String message) {
                WsConnection c = find(socket);
                if (c == null) return;
                if (message.getBytes(StandardCharsets.UTF_8).length > 16 * 1024) {
                    c.send(Envelope.error(null, null, ErrorCodes.FRAME_TOO_LARGE, "Frame tối đa 16 KiB.", false)); c.close(); return;
                }
                try { chat.handle(c, JsonCodec.decodeRequest(message)); }
                catch (ProtocolException e) { c.send(Envelope.error(e.getRequestId(), null, e.getCode(), e.getMessage(), false)); }
            }
            @Override public void onMessage(WebSocket socket, java.nio.ByteBuffer message) {
                socket.close(1003, "Only text frames are supported");
            }
            @Override public void onClose(WebSocket socket, int code, String reason, boolean remote) {
                WsConnection c = find(socket); if (c != null) c.close();
            }
            @Override public void onError(WebSocket socket, Exception ex) {
                if (ex != null) System.err.println("[WS] " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }
            @Override public void onStart() { started.set(true); }
        };
        server.start();
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (!started.get() && System.nanoTime() < deadline) Thread.sleep(10);
        if (!started.get()) throw new IllegalStateException("WebSocket server did not start");
        System.out.println("[WS] Lắng nghe " + config.wsBindAddress() + ":" + server.getPort());
    }

    private WsConnection find(WebSocket socket) {
        return connections.stream().filter(c -> c.socket == socket).findFirst().orElse(null);
    }
    public int port() { return server.getPort(); }
    public int activeConnections() { return connections.size(); }
    public void stop(int timeoutMillis) {
        if (server != null) try { server.stop(timeoutMillis); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private final class WsConnection implements ClientConnection {
        private final WebSocket socket;
        private final String id = UUID.randomUUID().toString();
        private final AtomicBoolean closed = new AtomicBoolean();
        private WsConnection(WebSocket socket) { this.socket = socket; }
        public String id() { return id; }
        public String remoteAddress() { return socket.getRemoteSocketAddress().getAddress().getHostAddress(); }
        public boolean send(Envelope envelope) {
            if (closed.get() || !socket.isOpen()) return false;
            try { socket.send(JsonCodec.encode(envelope)); return true; }
            catch (RuntimeException ex) { close(); return false; }
        }
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            connections.remove(this); chat.onDisconnect(this);
            if (socket.isOpen()) socket.close();
        }
    }
}
