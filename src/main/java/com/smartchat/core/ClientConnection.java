package com.smartchat.core;

import com.smartchat.protocol.Envelope;

/** Một kết nối client bất kể transport (TCP hôm nay, WebSocket ở D2.3). Core chỉ biết interface này. */
public interface ClientConnection {

    /** ID duy nhất của kết nối (do server gán). */
    String id();

    String remoteAddress();

    /**
     * Xếp gói tin vào hàng đợi gửi (không chặn, không ném exception).
     *
     * @return false nếu kết nối đã đóng hoặc hàng đợi đầy (client chậm sẽ bị ngắt)
     */
    boolean send(Envelope envelope);

    /** Đóng kết nối, idempotent. */
    void close();
}
