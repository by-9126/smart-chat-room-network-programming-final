package com.smartchat.protocol;

import com.google.gson.JsonObject;

import java.time.Instant;

/** Một gói tin theo PROTOCOL.md v1. Bất biến sau khi tạo. */
public final class Envelope {

    public static final int VERSION = 1;

    private final MessageType type;
    private final String requestId;
    private final Long roomId;
    private final JsonObject payload;
    private final String timestamp;

    public Envelope(MessageType type, String requestId, Long roomId, JsonObject payload, String timestamp) {
        this.type = type;
        this.requestId = requestId;
        this.roomId = roomId;
        this.payload = payload == null ? new JsonObject() : payload;
        this.timestamp = timestamp;
    }

    public MessageType type() {
        return type;
    }

    public String requestId() {
        return requestId;
    }

    public Long roomId() {
        return roomId;
    }

    public JsonObject payload() {
        return payload;
    }

    public String timestamp() {
        return timestamp;
    }

    // ---- factory cho response/event của server (tự gắn timestamp UTC ISO 8601) ----

    public static Envelope request(MessageType type, String requestId, Long roomId, JsonObject payload) {
        return new Envelope(type, requestId, roomId, payload, null);
    }

    public static Envelope ack(String requestId, Long roomId, JsonObject payload) {
        return new Envelope(MessageType.ACK, requestId, roomId, payload, Instant.now().toString());
    }

    public static Envelope event(MessageType type, Long roomId, JsonObject payload) {
        return new Envelope(type, null, roomId, payload, Instant.now().toString());
    }

    public static Envelope response(MessageType type, String requestId, Long roomId, JsonObject payload) {
        return new Envelope(type, requestId, roomId, payload, Instant.now().toString());
    }

    public static Envelope error(String requestId, Long roomId, String code, String message, boolean retryable) {
        JsonObject p = new JsonObject();
        p.addProperty("code", code);
        p.addProperty("message", message);
        p.addProperty("retryable", retryable);
        return new Envelope(MessageType.ERROR, requestId, roomId, p, Instant.now().toString());
    }

    // ---- tiện ích đọc payload ----

    public String payloadString(String key) {
        var e = payload.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null;
    }
}
