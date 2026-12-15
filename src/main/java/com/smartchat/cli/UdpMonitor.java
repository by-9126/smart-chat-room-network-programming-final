package com.smartchat.cli;

import com.smartchat.config.Config;
import com.smartchat.transport.udp.HeartbeatTracker;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Standalone UDP listener. Silence means UNREACHABLE, not proof that the server is dead. */
public final class UdpMonitor {
    private static final int MAX_DATAGRAM_BYTES = 1200;
    private final HeartbeatTracker tracker = new HeartbeatTracker();
    private volatile boolean running = true;

    private UdpMonitor() { }

    public static void main(String[] args) throws Exception {
        Config config = Config.load();
        int port = args.length > 0 ? Integer.parseInt(args[0]) : config.udpMonitorPort();
        long timeoutMs = Math.max(1000, config.heartbeatTimeoutMs());
        new UdpMonitor().listen(port, timeoutMs);
    }

    private void listen(int port, long timeoutMs) throws Exception {
        ScheduledExecutorService checker = Executors.newSingleThreadScheduledExecutor();
        try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress("0.0.0.0", port))) {
            socket.setSoTimeout(1000);
            System.out.println("[UDP Monitor] Listening on :" + port + ", timeout=" + timeoutMs + "ms");
            checker.scheduleAtFixedRate(() -> reportExpired(timeoutMs), 1, 1, TimeUnit.SECONDS);
            byte[] buffer = new byte[MAX_DATAGRAM_BYTES + 1];
            while (running) {
                DatagramPacket datagram = new DatagramPacket(buffer, buffer.length);
                try { socket.receive(datagram); }
                catch (java.net.SocketTimeoutException ignored) { continue; }
                if (datagram.getLength() > MAX_DATAGRAM_BYTES) continue;
                accept(datagram);
            }
        } finally {
            running = false;
            checker.shutdownNow();
        }
    }

    private void accept(DatagramPacket datagram) {
        try {
            HeartbeatTracker.Update update = tracker.accept(datagram.getData(), datagram.getLength(), System.nanoTime());
            if (update == null) return;
            var h = update.heartbeat();
            if (update.sequenceGap() > 0) {
                System.out.println("[UDP Monitor] " + h.serverId() + " sequence gap=" + update.sequenceGap());
            }
            System.out.printf("[UDP Monitor] %s seq=%d source=%s online=%d connections=%d rooms=%d processed=%d blocked=%d%n",
                    h.serverId(), h.seq(), datagram.getAddress().getHostAddress(), h.onlineUsers(),
                    h.connections(), h.activeRooms(), h.processedMessages(), h.blockedMessages());
        } catch (RuntimeException e) {
            System.err.println("[UDP Monitor] Ignored invalid heartbeat");
        }
    }

    private void reportExpired(long timeoutMs) {
        tracker.expired(System.nanoTime(), TimeUnit.MILLISECONDS.toNanos(timeoutMs)).forEach(id ->
                System.out.println("[UDP Monitor] UNREACHABLE " + id + " (no valid heartbeat for " + timeoutMs + "ms)"));
    }
}
