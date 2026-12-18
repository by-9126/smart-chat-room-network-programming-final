package com.smartchat.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

class JsonCodecTest {

    private static String code(String json) {
        return assertThrows(ProtocolException.class, () -> JsonCodec.decodeRequest(json)).getCode();
    }

    @Test
    void roundTripPreservesUnicodeQuotesAndNewlines() throws Exception {
        String content = "Xin chào \"thế giới\"\nDòng 2 \\ tab\t😀";
        JsonObject p = new JsonObject();
        p.addProperty("content", content);
        String wire = JsonCodec.encode(Envelope.request(MessageType.CHAT, "req-1", 7L, p));

        assertFalse(wire.contains("\n"), "frame NDJSON không được chứa LF thô");
        Envelope back = JsonCodec.decodeRequest(wire);
        assertEquals(MessageType.CHAT, back.type());
        assertEquals("req-1", back.requestId());
        assertEquals(7L, back.roomId());
        assertEquals(content, back.payloadString("content"));
    }

    @Test
    void protocolExampleFromSpecParses() throws Exception {
        Envelope e = JsonCodec.decodeRequest(
                "{\"v\":1,\"type\":\"CHAT\",\"requestId\":\"req-001\",\"roomId\":1,\"payload\":{\"content\":\"Xin chào!\"}}");
        assertEquals("Xin chào!", e.payloadString("content"));
    }

    @Test
    void missingPayloadDefaultsToEmptyObject() throws Exception {
        Envelope e = JsonCodec.decodeRequest("{\"v\":1,\"type\":\"PING\",\"requestId\":\"a\"}");
        assertNotNull(e.payload());
        assertNull(e.roomId());
    }

    @Test
    void malformedJsonIsRejected() {
        assertEquals(ErrorCodes.INVALID_JSON, code("{\"v\":1,\"type\":\"PING\""));
        assertEquals(ErrorCodes.INVALID_JSON, code("hello"));
        assertEquals(ErrorCodes.INVALID_JSON, code(""));
        assertEquals(ErrorCodes.INVALID_JSON, code("[1,2,3]"));
        assertEquals(ErrorCodes.INVALID_JSON, code("\"just a string\""));
        assertEquals(ErrorCodes.INVALID_JSON, code("{\"v\":1} trailing"));
        assertEquals(ErrorCodes.INVALID_JSON, code("{\"v\":1}{\"v\":1}"));
    }

    @Test
    void lenientJsonSyntaxIsRejected() {
        assertEquals(ErrorCodes.INVALID_JSON, code("{'v':1,'type':'PING','requestId':'a'}"));
        assertEquals(ErrorCodes.INVALID_JSON, code("{v:1,type:\"PING\",requestId:\"a\"}"));
        assertEquals(ErrorCodes.INVALID_JSON, code("{\"v\":1,\"type\":\"PING\",\"requestId\":\"a\",}"));
    }

    @Test
    void versionIsValidated() {
        assertEquals(ErrorCodes.UNSUPPORTED_VERSION, code("{\"v\":2,\"type\":\"PING\",\"requestId\":\"a\"}"));
        assertEquals(ErrorCodes.INVALID_REQUEST, code("{\"type\":\"PING\",\"requestId\":\"a\"}"));
        assertEquals(ErrorCodes.INVALID_REQUEST, code("{\"v\":\"1\",\"type\":\"PING\",\"requestId\":\"a\"}"));
    }

    @Test
    void typeIsValidated() {
        assertEquals(ErrorCodes.INVALID_REQUEST, code("{\"v\":1,\"type\":\"NOPE\",\"requestId\":\"a\"}"));
        assertEquals(ErrorCodes.INVALID_REQUEST, code("{\"v\":1,\"type\":\"chat\",\"requestId\":\"a\"}"));
        assertEquals(ErrorCodes.INVALID_REQUEST, code("{\"v\":1,\"requestId\":\"a\"}"));
        assertEquals(ErrorCodes.INVALID_REQUEST, code("{\"v\":1,\"type\":5,\"requestId\":\"a\"}"));
    }

    @Test
    void clientCannotSendServerOnlyTypes() {
        assertEquals(ErrorCodes.INVALID_REQUEST, code("{\"v\":1,\"type\":\"MESSAGE\",\"requestId\":\"a\"}"));
        assertEquals(ErrorCodes.INVALID_REQUEST, code("{\"v\":1,\"type\":\"ACK\",\"requestId\":\"a\"}"));
    }

    @Test
    void requestIdIsRequiredAndBounded() {
        assertEquals(ErrorCodes.INVALID_REQUEST, code("{\"v\":1,\"type\":\"PING\"}"));
        assertEquals(ErrorCodes.INVALID_REQUEST, code("{\"v\":1,\"type\":\"PING\",\"requestId\":\"\"}"));
        assertEquals(ErrorCodes.INVALID_REQUEST, code("{\"v\":1,\"type\":\"PING\",\"requestId\":123}"));
        assertEquals(ErrorCodes.INVALID_REQUEST,
                code("{\"v\":1,\"type\":\"PING\",\"requestId\":\"" + "x".repeat(65) + "\"}"));
    }

    @Test
    void errorKeepsRequestIdWhenKnown() {
        ProtocolException e = assertThrows(ProtocolException.class,
                () -> JsonCodec.decodeRequest("{\"v\":9,\"type\":\"PING\",\"requestId\":\"abc\"}"));
        assertEquals("abc", e.getRequestId());
    }

    @Test
    void roomIdAndPayloadTypesAreValidated() {
        assertEquals(ErrorCodes.INVALID_REQUEST,
                code("{\"v\":1,\"type\":\"CHAT\",\"requestId\":\"a\",\"roomId\":1.5}"));
        assertEquals(ErrorCodes.INVALID_REQUEST,
                code("{\"v\":1,\"type\":\"CHAT\",\"requestId\":\"a\",\"roomId\":\"1\"}"));
        assertEquals(ErrorCodes.INVALID_REQUEST,
                code("{\"v\":1,\"type\":\"CHAT\",\"requestId\":\"a\",\"payload\":[1]}"));
    }

    @Test
    void decodeAnyAcceptsServerEventsWithoutRequestId() throws Exception {
        Envelope e = JsonCodec.decodeAny(JsonCodec.encode(
                Envelope.event(MessageType.MESSAGE, 3L, new JsonObject())));
        assertEquals(MessageType.MESSAGE, e.type());
        assertNull(e.requestId());
        assertNotNull(e.timestamp());
    }

    @Test
    void errorEnvelopeMatchesContract() throws Exception {
        Envelope e = JsonCodec.decodeAny(JsonCodec.encode(
                Envelope.error("r1", 2L, ErrorCodes.MESSAGE_BLOCKED, "Tin nhắn không phù hợp.", false)));
        assertEquals(MessageType.ERROR, e.type());
        assertEquals("r1", e.requestId());
        assertEquals(ErrorCodes.MESSAGE_BLOCKED, e.payloadString("code"));
        assertEquals("Tin nhắn không phù hợp.", e.payloadString("message"));
    }
}
