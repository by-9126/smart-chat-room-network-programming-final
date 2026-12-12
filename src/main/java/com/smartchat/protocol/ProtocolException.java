package com.smartchat.protocol;

/** Lỗi giao thức: mang mã lỗi để trả ERROR cho client; requestId có thể biết hoặc không. */
public class ProtocolException extends Exception {

    private final String code;
    private final String requestId;

    public ProtocolException(String code, String message) {
        this(code, message, null);
    }

    public ProtocolException(String code, String message, String requestId) {
        super(message);
        this.code = code;
        this.requestId = requestId;
    }

    public String getCode() {
        return code;
    }

    /** requestId đã đọc được trước khi lỗi (có thể null). */
    public String getRequestId() {
        return requestId;
    }
}
