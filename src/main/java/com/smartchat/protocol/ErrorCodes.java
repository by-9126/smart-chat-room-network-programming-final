package com.smartchat.protocol;

/** Mã lỗi theo PROTOCOL.md §5. */
public final class ErrorCodes {
    public static final String INVALID_JSON = "INVALID_JSON";
    public static final String INVALID_REQUEST = "INVALID_REQUEST";
    public static final String UNSUPPORTED_VERSION = "UNSUPPORTED_VERSION";
    public static final String FRAME_TOO_LARGE = "FRAME_TOO_LARGE";
    public static final String AUTH_REQUIRED = "AUTH_REQUIRED";
    public static final String AUTH_FAILED = "AUTH_FAILED";
    public static final String USERNAME_EXISTS = "USERNAME_EXISTS";
    public static final String ROOM_NOT_FOUND = "ROOM_NOT_FOUND";
    public static final String NOT_ROOM_MEMBER = "NOT_ROOM_MEMBER";
    public static final String RATE_LIMITED = "RATE_LIMITED";
    public static final String MESSAGE_BLOCKED = "MESSAGE_BLOCKED";
    public static final String SERVER_BUSY = "SERVER_BUSY";
    public static final String DB_UNAVAILABLE = "DB_UNAVAILABLE";
    public static final String AI_UNAVAILABLE = "AI_UNAVAILABLE";
    public static final String AI_TIMEOUT = "AI_TIMEOUT";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";

    private ErrorCodes() {
    }
}
