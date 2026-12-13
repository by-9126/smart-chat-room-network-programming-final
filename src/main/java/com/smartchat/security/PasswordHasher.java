package com.smartchat.security;

import at.favre.lib.crypto.bcrypt.BCrypt;

import java.nio.charset.StandardCharsets;

/**
 * Băm và kiểm tra mật khẩu bằng BCrypt (salt nằm trong chuỗi hash, không cần cột riêng).
 * Mật khẩu bị giới hạn 8–64 byte UTF-8, dưới giới hạn 72 byte của BCrypt để không bị cắt ngầm.
 */
public class PasswordHasher {

    public static final int MIN_BYTES = 8;
    public static final int MAX_BYTES = 64;

    private final int cost;
    private final String dummyHash;

    public PasswordHasher(int cost) {
        this.cost = cost;
        // hash giả để tốn thời gian tương đương khi username không tồn tại (giảm lộ user qua timing)
        this.dummyHash = BCrypt.withDefaults().hashToString(cost, "dummy-password-for-timing".toCharArray());
    }

    public static boolean isValidPassword(String password) {
        if (password == null) {
            return false;
        }
        int bytes = password.getBytes(StandardCharsets.UTF_8).length;
        return bytes >= MIN_BYTES && bytes <= MAX_BYTES;
    }

    public String hash(String password) {
        return BCrypt.withDefaults().hashToString(cost, password.toCharArray());
    }

    public boolean verify(String password, String hash) {
        if (password == null || hash == null) {
            return false;
        }
        return BCrypt.verifyer().verify(password.toCharArray(), hash).verified;
    }

    /** Gọi khi user không tồn tại để thời gian phản hồi giống trường hợp sai mật khẩu. */
    public void burnTime(String password) {
        if (password != null) {
            BCrypt.verifyer().verify(password.toCharArray(), dummyHash);
        }
    }
}
