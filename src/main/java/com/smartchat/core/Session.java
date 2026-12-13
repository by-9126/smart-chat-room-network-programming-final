package com.smartchat.core;

/** Danh tính đã xác thực gắn với một kết nối. */
public record Session(long userId, String username) {
}
