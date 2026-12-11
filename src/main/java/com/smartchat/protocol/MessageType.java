package com.smartchat.protocol;

import java.util.Locale;

/** Loại gói tin theo PROTOCOL.md v1. */
public enum MessageType {
    // ---- request từ client ----
    REGISTER(true), AUTH(true), LIST_ROOMS(true), CREATE_ROOM(true), JOIN_ROOM(true), LEAVE_ROOM(true),
    CHAT(true), HISTORY(true), ONLINE_USERS(true), TRANSLATE(true), SUMMARY(true), PING(true), LOGOUT(true),
    // ---- response/event từ server ----
    ACK(false), ERROR(false), ROOMS(false), MESSAGE(false), SYSTEM(false), PONG(false),
    TRANSLATION(false), SUMMARY_RESULT(false);

    private final boolean request;

    MessageType(boolean request) {
        this.request = request;
    }

    /** true nếu client được phép gửi loại này (bắt buộc có requestId). */
    public boolean isRequest() {
        return request;
    }

    /** @return null nếu không biết loại này. Phân biệt hoa thường: chỉ nhận đúng chữ in hoa. */
    public static MessageType parse(String s) {
        if (s == null) {
            return null;
        }
        try {
            MessageType t = valueOf(s);
            return t.name().equals(s) ? t : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public String toString() {
        return name().toUpperCase(Locale.ROOT);
    }
}
