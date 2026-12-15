package com.smartchat.transport.tcp;

import com.smartchat.config.Config;
import com.smartchat.core.ChatService;
import com.smartchat.protocol.Envelope;
import com.smartchat.protocol.ErrorCodes;
import com.smartchat.protocol.JsonCodec;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TCP server: một luồng accept + thread pool cố định để đọc blocking.
 * Giới hạn số kết nối (mặc định 50); vượt giới hạn thì trả SERVER_BUSY rồi đóng socket,
 * không có hàng chờ vô hạn (SynchronousQueue + AbortPolicy).
 */
public class TcpServer {

    private final Config config;
    private final ChatService chat;
    private final AtomicInteger active = new AtomicInteger(0);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Set<TcpClientHandler> handlers = ConcurrentHashMap.newKeySet();

    private ServerSocket serverSocket;
    private ThreadPoolExecutor workers;
    private Thread acceptThread;

    public TcpServer(Config config, ChatService chat) {
        this.config = config;
        this.chat = chat;
    }

    /** Mở cổng và bắt đầu nhận kết nối. TCP_PORT=0 để hệ điều hành chọn cổng (dùng trong test). */
    public void start() throws IOException {
        int maxConn = config.tcpMaxConnections();
        int threads = Math.max(config.tcpWorkerThreads(), maxConn);
        workers = new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS, new SynchronousQueue<>(),
                r -> {
                    Thread t = new Thread(r);
                    t.setName("tcp-worker-" + t.threadId());
                    t.setDaemon(true);
                    return t;
                }, new ThreadPoolExecutor.AbortPolicy());

        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(InetAddress.getByName(config.tcpBindAddress()), config.tcpPort()), 50);
        running.set(true);
        acceptThread = new Thread(this::acceptLoop, "tcp-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        System.out.println("[TCP] Lắng nghe " + serverSocket.getInetAddress().getHostAddress() + ":"
                + serverSocket.getLocalPort() + " (tối đa " + maxConn + " kết nối, " + threads + " worker)");
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    public int activeConnections() {
        return active.get();
    }

    private void acceptLoop() {
        while (running.get()) {
            Socket socket;
            try {
                socket = serverSocket.accept();
            } catch (IOException e) {
                if (running.get()) {
                    System.err.println("[TCP] Lỗi accept: " + e.getMessage());
                }
                continue;
            }
            if (active.incrementAndGet() > config.tcpMaxConnections()) {
                active.decrementAndGet();
                reject(socket);
                continue;
            }
            TcpClientHandler handler = new TcpClientHandler(socket, chat, () -> active.decrementAndGet());
            handlers.add(handler);
            try {
                workers.execute(() -> {
                    try {
                        handler.run();
                    } finally {
                        handlers.remove(handler);
                    }
                });
            } catch (RejectedExecutionException e) {
                handlers.remove(handler);
                active.decrementAndGet();
                reject(socket);
            }
        }
    }

    private void reject(Socket socket) {
        try (socket) {
            socket.setSoTimeout(1000);
            byte[] line = (JsonCodec.encode(Envelope.error(null, null, ErrorCodes.SERVER_BUSY,
                    "Server đã đạt giới hạn kết nối.", true)) + "\n").getBytes(StandardCharsets.UTF_8);
            socket.getOutputStream().write(line);
            socket.getOutputStream().flush();
        } catch (IOException ignored) {
            // client đã đi
        }
    }

    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        try {
            serverSocket.close();
        } catch (IOException ignored) {
            // đóng im lặng
        }
        for (TcpClientHandler h : handlers) {
            h.close();
        }
        workers.shutdownNow();
    }
}
