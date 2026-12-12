package com.smartchat.protocol;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;

/** Chuyển đổi Envelope ↔ JSON (một object, không xuống dòng). Parse nghiêm ngặt, không dùng reflection. */
public final class JsonCodec {

    public static final int MAX_REQUEST_ID_LENGTH = 64;

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private JsonCodec() {
    }

    /** Serialize thành một dòng JSON (Gson không chèn newline; xuống dòng trong chuỗi được escape). */
    public static String encode(Envelope e) {
        JsonObject o = new JsonObject();
        o.addProperty("v", Envelope.VERSION);
        o.addProperty("type", e.type().name());
        if (e.requestId() != null) {
            o.addProperty("requestId", e.requestId());
        }
        if (e.roomId() != null) {
            o.addProperty("roomId", e.roomId());
        }
        o.add("payload", e.payload());
        if (e.timestamp() != null) {
            o.addProperty("timestamp", e.timestamp());
        }
        return GSON.toJson(o);
    }

    /** Giải mã request từ client: bắt buộc type là request và có requestId. */
    public static Envelope decodeRequest(String json) throws ProtocolException {
        return decode(json, true);
    }

    /** Giải mã gói tin bất kỳ (CLI/test đọc response và event của server). */
    public static Envelope decodeAny(String json) throws ProtocolException {
        return decode(json, false);
    }

    private static Envelope decode(String json, boolean requestOnly) throws ProtocolException {
        JsonObject o = parseObject(json);

        String requestId = null;
        JsonElement rid = o.get("requestId");
        if (rid != null && !rid.isJsonNull()) {
            if (!rid.isJsonPrimitive() || !rid.getAsJsonPrimitive().isString()
                    || rid.getAsString().isEmpty() || rid.getAsString().length() > MAX_REQUEST_ID_LENGTH) {
                throw new ProtocolException(ErrorCodes.INVALID_REQUEST,
                        "requestId phải là chuỗi 1-" + MAX_REQUEST_ID_LENGTH + " ký tự");
            }
            requestId = rid.getAsString();
        }

        JsonElement v = o.get("v");
        if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber()) {
            throw new ProtocolException(ErrorCodes.INVALID_REQUEST, "Thiếu trường v (số nguyên)", requestId);
        }
        if (!"1".equals(v.getAsString())) {
            throw new ProtocolException(ErrorCodes.UNSUPPORTED_VERSION,
                    "Chỉ hỗ trợ protocol v1", requestId);
        }

        JsonElement t = o.get("type");
        if (t == null || !t.isJsonPrimitive() || !t.getAsJsonPrimitive().isString()) {
            throw new ProtocolException(ErrorCodes.INVALID_REQUEST, "Thiếu trường type", requestId);
        }
        MessageType type = MessageType.parse(t.getAsString());
        if (type == null) {
            throw new ProtocolException(ErrorCodes.INVALID_REQUEST, "type không hợp lệ", requestId);
        }
        if (requestOnly) {
            if (!type.isRequest()) {
                throw new ProtocolException(ErrorCodes.INVALID_REQUEST,
                        "Client không được gửi loại " + type, requestId);
            }
            if (requestId == null) {
                throw new ProtocolException(ErrorCodes.INVALID_REQUEST, "Thiếu requestId");
            }
        }

        Long roomId = null;
        JsonElement r = o.get("roomId");
        if (r != null && !r.isJsonNull()) {
            if (!r.isJsonPrimitive() || !r.getAsJsonPrimitive().isNumber()) {
                throw new ProtocolException(ErrorCodes.INVALID_REQUEST, "roomId phải là số nguyên", requestId);
            }
            try {
                roomId = Long.parseLong(r.getAsString());
            } catch (NumberFormatException ex) {
                throw new ProtocolException(ErrorCodes.INVALID_REQUEST, "roomId phải là số nguyên", requestId);
            }
        }

        JsonObject payload = new JsonObject();
        JsonElement p = o.get("payload");
        if (p != null && !p.isJsonNull()) {
            if (!p.isJsonObject()) {
                throw new ProtocolException(ErrorCodes.INVALID_REQUEST, "payload phải là object", requestId);
            }
            payload = p.getAsJsonObject();
        }

        String ts = null;
        JsonElement tsEl = o.get("timestamp");
        if (tsEl != null && tsEl.isJsonPrimitive() && tsEl.getAsJsonPrimitive().isString()) {
            ts = tsEl.getAsString();
        }
        return new Envelope(type, requestId, roomId, payload, ts);
    }

    private static JsonObject parseObject(String json) throws ProtocolException {
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            JsonElement e = JsonParser.parseReader(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new ProtocolException(ErrorCodes.INVALID_JSON, "Dữ liệu thừa sau JSON");
            }
            if (!e.isJsonObject()) {
                throw new ProtocolException(ErrorCodes.INVALID_JSON, "Gói tin phải là một JSON object");
            }
            return e.getAsJsonObject();
        } catch (ProtocolException pe) {
            throw pe;
        } catch (IOException | RuntimeException ex) {
            // JsonSyntaxException, MalformedJsonException, EOF, ... đều là JSON sai
            throw new ProtocolException(ErrorCodes.INVALID_JSON, "JSON không hợp lệ");
        }
    }
}
