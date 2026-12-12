package com.smartchat.protocol;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Tách luồng byte TCP thành các frame NDJSON (mỗi frame kết thúc bằng LF).
 * TCP là byte stream: một lần read có thể chứa nửa frame hoặc nhiều frame, nên reader tự đệm.
 * Giới hạn kích thước được kiểm tra trong lúc đọc, không cấp phát vô hạn.
 */
public final class FrameReader {

    /** Giới hạn frame request: 16 KiB UTF-8 (không tính LF). */
    public static final int MAX_FRAME_BYTES = 16 * 1024;

    private final InputStream in;
    private final int maxFrameBytes;
    private final byte[] buf = new byte[4096];
    private int pos = 0;
    private int limit = 0;
    private boolean eof = false;

    public FrameReader(InputStream in) {
        this(in, MAX_FRAME_BYTES);
    }

    public FrameReader(InputStream in, int maxFrameBytes) {
        this.in = in;
        this.maxFrameBytes = maxFrameBytes;
    }

    /** Frame vượt giới hạn: không thể đồng bộ lại an toàn, caller nên gửi lỗi rồi đóng kết nối. */
    public static final class FrameTooLargeException extends IOException {
        public FrameTooLargeException(int max) {
            super("Frame vượt quá " + max + " byte");
        }
    }

    /**
     * Đọc frame tiếp theo (không gồm LF/CR cuối), bỏ qua dòng trống.
     *
     * @return chuỗi UTF-8 của frame, hoặc null khi hết stream sạch (không còn byte dở dang)
     * @throws FrameTooLargeException frame vượt giới hạn
     * @throws ProtocolException      frame không phải UTF-8 hợp lệ (INVALID_JSON); có thể đọc tiếp frame sau
     * @throws IOException            lỗi mạng, hoặc stream đứt giữa chừng khi frame chưa kết thúc bằng LF
     */
    public String readFrame() throws IOException, ProtocolException {
        while (true) {
            ByteArrayOutputStream frame = new ByteArrayOutputStream(256);
            boolean complete = false;
            while (!complete) {
                if (pos >= limit) {
                    if (eof || !fill()) {
                        if (frame.size() == 0) {
                            return null;
                        }
                        throw new IOException("Kết nối đóng khi frame chưa kết thúc");
                    }
                }
                int start = pos;
                while (pos < limit && buf[pos] != '\n') {
                    pos++;
                }
                int chunk = pos - start;
                if (frame.size() + chunk > maxFrameBytes + 1) { // +1 chừa chỗ cho CR cuối
                    throw new FrameTooLargeException(maxFrameBytes);
                }
                frame.write(buf, start, chunk);
                if (pos < limit) { // gặp LF
                    pos++;
                    complete = true;
                }
            }
            byte[] bytes = frame.toByteArray();
            int len = bytes.length;
            if (len > 0 && bytes[len - 1] == '\r') {
                len--;
            }
            if (len > maxFrameBytes) {
                throw new FrameTooLargeException(maxFrameBytes);
            }
            if (len == 0) {
                continue; // dòng trống: bỏ qua
            }
            return decodeUtf8(bytes, len);
        }
    }

    private boolean fill() throws IOException {
        int n = in.read(buf, 0, buf.length);
        if (n < 0) {
            eof = true;
            return false;
        }
        pos = 0;
        limit = n;
        return true;
    }

    private static String decodeUtf8(byte[] bytes, int len) throws ProtocolException {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, 0, len))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new ProtocolException(ErrorCodes.INVALID_JSON, "Frame không phải UTF-8 hợp lệ");
        }
    }
}
