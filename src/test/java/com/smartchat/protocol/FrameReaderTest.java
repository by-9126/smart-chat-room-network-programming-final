package com.smartchat.protocol;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** T01: TCP frame split/coalesced, malformed, oversize. */
class FrameReaderTest {

    /** Stream trả về tối đa n byte mỗi lần read, mô phỏng TCP chia nhỏ segment. */
    private static InputStream chunked(byte[] data, int n) {
        return new ByteArrayInputStream(data) {
            @Override
            public synchronized int read(byte[] b, int off, int len) {
                return super.read(b, off, Math.min(len, n));
            }
        };
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void coalescedFramesInOneRead() throws Exception {
        FrameReader r = new FrameReader(new ByteArrayInputStream(utf8("{\"a\":1}\n{\"b\":2}\n{\"c\":3}\n")));
        assertEquals("{\"a\":1}", r.readFrame());
        assertEquals("{\"b\":2}", r.readFrame());
        assertEquals("{\"c\":3}", r.readFrame());
        assertNull(r.readFrame());
    }

    @Test
    void frameSplitAcrossManyReads() throws Exception {
        String msg = "{\"content\":\"Xin chào 😀 thế giới\"}";
        FrameReader r = new FrameReader(chunked(utf8(msg + "\n" + msg + "\n"), 1));
        assertEquals(msg, r.readFrame()); // multi-byte UTF-8 bị cắt giữa chừng vẫn ghép đúng
        assertEquals(msg, r.readFrame());
        assertNull(r.readFrame());
    }

    @Test
    void crlfAndBlankLinesAreHandled() throws Exception {
        FrameReader r = new FrameReader(new ByteArrayInputStream(utf8("\n\r\n{\"a\":1}\r\n\n{\"b\":2}\n")));
        assertEquals("{\"a\":1}", r.readFrame());
        assertEquals("{\"b\":2}", r.readFrame());
        assertNull(r.readFrame());
    }

    @Test
    void frameExactlyAtLimitIsAccepted() throws Exception {
        String body = "x".repeat(100);
        FrameReader r = new FrameReader(new ByteArrayInputStream(utf8(body + "\n")), 100);
        assertEquals(body, r.readFrame());
    }

    @Test
    void oversizeFrameIsRejectedBeforeNewline() {
        // không có LF: reader phải từ chối khi vượt giới hạn, không đọc vô hạn
        FrameReader r = new FrameReader(chunked(utf8("x".repeat(500)), 7), 100);
        assertThrows(FrameReader.FrameTooLargeException.class, r::readFrame);
    }

    @Test
    void oversizeFrameWithNewlineIsRejected() {
        FrameReader r = new FrameReader(new ByteArrayInputStream(utf8("x".repeat(101) + "\n")), 100);
        assertThrows(FrameReader.FrameTooLargeException.class, r::readFrame);
    }

    @Test
    void defaultLimitIs16KiB() {
        FrameReader r = new FrameReader(new ByteArrayInputStream(utf8("x".repeat(16 * 1024 + 1) + "\n")));
        assertThrows(FrameReader.FrameTooLargeException.class, r::readFrame);
    }

    @Test
    void invalidUtf8ReportsProtocolErrorAndNextFrameStillReadable() throws Exception {
        byte[] bad = {'{', (byte) 0xC3, (byte) 0x28, '}', '\n'};
        byte[] good = utf8("{\"ok\":true}\n");
        byte[] all = new byte[bad.length + good.length];
        System.arraycopy(bad, 0, all, 0, bad.length);
        System.arraycopy(good, 0, all, bad.length, good.length);
        FrameReader r = new FrameReader(new ByteArrayInputStream(all));
        ProtocolException e = assertThrows(ProtocolException.class, r::readFrame);
        assertEquals(ErrorCodes.INVALID_JSON, e.getCode());
        assertEquals("{\"ok\":true}", r.readFrame());
    }

    @Test
    void streamEndingMidFrameIsAnIoError() {
        FrameReader r = new FrameReader(new ByteArrayInputStream(utf8("{\"a\":")));
        assertThrows(IOException.class, r::readFrame);
    }

    @Test
    void emptyStreamReturnsNull() throws Exception {
        assertNull(new FrameReader(new ByteArrayInputStream(new byte[0])).readFrame());
        assertArrayEquals(new byte[0], new byte[0]);
    }
}
