package com.smartchat.transport.udp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.smartchat.ai.ModerationClient;
import com.smartchat.config.Config;
import com.smartchat.core.BroadcastManager;
import com.smartchat.core.ChatService;
import com.smartchat.core.SessionRegistry;
import com.smartchat.dao.MessageDao;
import com.smartchat.dao.RoomDao;
import com.smartchat.dao.UserDao;
import org.junit.jupiter.api.Test;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

class UdpHeartbeatSenderTest {
    @Test
    void sendsSmallSequencedHeartbeatWithoutChatContent() throws Exception {
        try (DatagramSocket monitor = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            monitor.setSoTimeout(2500);
            Config config = Config.of(Map.of("UDP_MONITOR_HOST", "127.0.0.1",
                    "UDP_MONITOR_PORT", String.valueOf(monitor.getLocalPort()),
                    "HEARTBEAT_SERVER_ID", "test", "HEARTBEAT_INTERVAL_MS", "1000"));
            SessionRegistry sessions = new SessionRegistry();
            ChatService chat = new ChatService(sessions, new BroadcastManager(), new UserDao(null),
                    new RoomDao(null), new MessageDao(null), 4, 10, 10, Duration.ofMinutes(1), config,
                    text -> CompletableFuture.completedFuture(new ModerationClient.Result(false, 0, "test")));
            try (UdpHeartbeatSender sender = new UdpHeartbeatSender(config, chat, sessions, () -> 3)) {
                sender.start();
                byte[] buffer = new byte[1201];
                DatagramPacket datagram = new DatagramPacket(buffer, buffer.length);
                monitor.receive(datagram);
                assertTrue(datagram.getLength() <= 1200);
                var heartbeat = new Gson().fromJson(new String(buffer, 0, datagram.getLength(), StandardCharsets.UTF_8),
                        UdpHeartbeatSender.Heartbeat.class);
                assertEquals(1, heartbeat.v()); assertEquals("HEARTBEAT", heartbeat.type());
                assertTrue(heartbeat.serverId().startsWith("test-")); assertEquals(1, heartbeat.seq());
                assertEquals(3, heartbeat.connections()); assertEquals(0, heartbeat.processedMessages());
                assertFalseJsonHasText(buffer, datagram.getLength());
            } finally { chat.close(); }
        }
    }

    private static void assertFalseJsonHasText(byte[] bytes, int length) {
        String json = new String(bytes, 0, length, StandardCharsets.UTF_8);
        assertTrue(!json.contains("content") && !json.contains("password"));
    }
}
