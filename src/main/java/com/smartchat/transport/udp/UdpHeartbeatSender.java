package com.smartchat.transport.udp;

import com.google.gson.Gson;
import com.smartchat.config.Config;
import com.smartchat.core.ChatService;
import com.smartchat.core.SessionRegistry;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntSupplier;

/** Sends health counters only; no chat content or credentials are included in UDP packets. */
public final class UdpHeartbeatSender implements AutoCloseable {
    private static final int MAX_DATAGRAM_BYTES = 1200;
    private final Config config;
    private final ChatService chat;
    private final SessionRegistry sessions;
    private final IntSupplier connections;
    private final String serverId;
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicBoolean running = new AtomicBoolean();
    private final Gson gson = new Gson();
    private ScheduledExecutorService scheduler;
    private DatagramSocket socket;
    private InetAddress monitorAddress;

    public UdpHeartbeatSender(Config config, ChatService chat, SessionRegistry sessions, IntSupplier connections) {
        this.config = config;
        this.chat = chat;
        this.sessions = sessions;
        this.connections = connections;
        String configured = config.heartbeatServerId();
        String prefix = configured.isBlank() ? "chat" : configured;
        this.serverId = prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    public void start() throws java.net.SocketException, java.net.UnknownHostException {
        if (!running.compareAndSet(false, true)) return;
        socket = new DatagramSocket();
        monitorAddress = InetAddress.getByName(config.udpMonitorHost());
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "udp-heartbeat"); t.setDaemon(true); return t;
        });
        long interval = Math.max(1000, config.heartbeatIntervalMs());
        scheduler.scheduleAtFixedRate(this::sendHeartbeat, 0, interval, TimeUnit.MILLISECONDS);
        System.out.println("[UDP] Heartbeat -> " + config.udpMonitorHost() + ":" + config.udpMonitorPort()
                + " every " + interval + "ms (serverId=" + serverId + ")");
    }

    private void sendHeartbeat() {
        if (!running.get()) return;
        try {
            Heartbeat packet = new Heartbeat(1, "HEARTBEAT", serverId, sequence.incrementAndGet(),
                    Instant.now().toString(), sessions.onlineUserCount(), connections.getAsInt(),
                    chat.activeRoomCount(), chat.processedMessageCount(), chat.blockedMessageCount());
            byte[] bytes = gson.toJson(packet).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_DATAGRAM_BYTES) throw new IllegalStateException("heartbeat exceeds UDP limit");
            socket.send(new DatagramPacket(bytes, bytes.length, monitorAddress, config.udpMonitorPort()));
        } catch (Exception e) {
            System.err.println("[UDP] Heartbeat send failed: " + e.getClass().getSimpleName());
        }
    }

    @Override
    public void close() {
        if (!running.compareAndSet(true, false)) return;
        if (scheduler != null) scheduler.shutdownNow();
        if (socket != null) socket.close();
    }

    public record Heartbeat(int v, String type, String serverId, long seq, String timestamp,
                            int onlineUsers, int connections, int activeRooms,
                            long processedMessages, long blockedMessages) { }
}
