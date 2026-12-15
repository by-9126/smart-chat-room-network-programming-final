package com.smartchat.transport.tcp;

import com.smartchat.core.ChatService;
import com.smartchat.core.ClientConnection;
import com.smartchat.protocol.Envelope;
import com.smartchat.protocol.ErrorCodes;
import com.smartchat.protocol.FrameReader;
import com.smartchat.protocol.JsonCodec;
import com.smartchat.protocol.ProtocolException;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Một kết nối TCP: luồng đọc (worker của pool) decode NDJSON → ChatService;
 * một luồng ghi riêng, tuần tự hóa mọi byte gửi ra từ hàng đợi có giới hạn.
 * Hàng đợi đầy = client chậm → ngắt kết nối thay vì tích lũy bộ nhớ.
 */
final class TcpClientHandler implements Runnable, ClientConnection {

    static final int OUTBOUND_QUEUE_CAPACITY = 128;

    /** Dấu hiệu cho writer: gửi nốt những gì đã xếp hàng rồi đóng socket. */
    private static final Object CLOSE_AFTER_FLUSH = new Object();

    private final String id = UUID.randomUUID().toString().substring(0, 8);
    private final Socket socket;
    private final ChatService chat;
    private final Runnable onClosed;
    private final BlockingQueue<Object> outbound = new ArrayBlockingQueue<>(OUTBOUND_QUEUE_CAPACITY);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile Thread writer;

    TcpClientHandler(Socket socket, ChatService chat, Runnable onClosed) {
        this.socket = socket;
        this.chat = chat;
        this.onClosed = onClosed;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String remoteAddress() {
        return socket.getInetAddress().getHostAddress();
    }

    @Override
    public boolean send(Envelope envelope) {
        if (closed.get()) {
            return false;
        }
        if (!outbound.offer(envelope)) {
            System.err.println("[TCP] " + id + " hàng đợi gửi đầy (client chậm) - ngắt kết nối");
            close();
            return false;
        }
        return true;
    }

    /** Xếp một ERROR rồi đóng sau khi gửi xong (dùng khi không thể đồng bộ lại stream). */
    private void sendErrorThenClose(Envelope error) {
        if (!closed.get() && outbound.offer(error) && outbound.offer(CLOSE_AFTER_FLUSH)) {
            return;
        }
        close();
    }

    @Override
    public void run() {
        try {
            socket.setTcpNoDelay(true);
            socket.setKeepAlive(true);
            writer = Thread.ofVirtual().name("tcp-writer-" + id).start(this::writeLoop);
            FrameReader reader = new FrameReader(socket.getInputStream());
            while (!closed.get()) {
                String frame;
                try {
                    frame = reader.readFrame();
                } catch (ProtocolException e) { // UTF-8 sai: frame đã bị bỏ, đọc tiếp được
                    send(Envelope.error(e.getRequestId(), null, e.getCode(), e.getMessage(), false));
                    continue;
                }
                if (frame == null) {
                    break; // client đóng sạch
                }
                try {
                    chat.handle(this, JsonCodec.decodeRequest(frame));
                } catch (ProtocolException e) {
                    send(Envelope.error(e.getRequestId(), null, e.getCode(), e.getMessage(), false));
                }
            }
        } catch (FrameReader.FrameTooLargeException e) {
            sendErrorThenClose(Envelope.error(null, null, ErrorCodes.FRAME_TOO_LARGE, e.getMessage(), false));
            joinWriter();
        } catch (IOException e) {
            // reset/đứt kết nối đột ngột: chỉ cần dọn dẹp ở finally
        } finally {
            close();
        }
    }

    private void joinWriter() {
        Thread w = writer;
        if (w != null) {
            try {
                w.join(2000);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void writeLoop() {
        try (OutputStream out = new BufferedOutputStream(socket.getOutputStream(), 8192)) {
            while (true) {
                Object item = outbound.take();
                if (item == CLOSE_AFTER_FLUSH) {
                    out.flush();
                    break;
                }
                byte[] bytes = (JsonCodec.encode((Envelope) item) + "\n").getBytes(StandardCharsets.UTF_8);
                out.write(bytes);
                if (outbound.isEmpty()) {
                    out.flush();
                }
            }
        } catch (IOException e) {
            // client đã đi
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            close();
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            socket.close();
        } catch (IOException ignored) {
            // đóng im lặng
        }
        Thread w = writer;
        if (w != null) {
            w.interrupt();
        }
        outbound.clear();
        chat.onDisconnect(this);
        onClosed.run();
    }
}
