package com.smartchat.dao;

import com.smartchat.config.Config;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/**
 * Tạo JDBC Connection mới cho mỗi thao tác (không chia sẻ Connection giữa các thread).
 * Session timezone được ép về UTC để created_at nhất quán (DATABASE.md).
 * SSL tắt vì MySQL chạy loopback trong môi trường demo; triển khai thật cần bật TLS.
 */
public class ConnectionFactory {

    private static final String PARAMS = "useUnicode=true&characterEncoding=UTF-8"
            + "&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
            + "&sslMode=DISABLED&allowPublicKeyRetrieval=true&connectTimeout=3000&socketTimeout=15000";

    private final String url;
    private final String user;
    private final String password;

    public ConnectionFactory(Config config) {
        this(config.dbUrl(), config.dbUser(), config.dbPassword());
    }

    public ConnectionFactory(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    public Connection get() throws SQLException {
        return DriverManager.getConnection(withParams(url), user, password);
    }

    /** Kết nối tới server MySQL không chọn database (dùng khi tạo database). */
    public Connection getServerLevel() throws SQLException {
        return DriverManager.getConnection(withParams(serverUrl()), user, password);
    }

    /** Tên database lấy từ URL; chỉ cho phép [A-Za-z0-9_] để an toàn khi ghép vào DDL. */
    public String databaseName() {
        String path = url.substring(url.indexOf("//") + 2);
        int slash = path.indexOf('/');
        if (slash < 0) {
            throw new IllegalStateException("DB_URL thiếu tên database");
        }
        String name = path.substring(slash + 1);
        int q = name.indexOf('?');
        if (q >= 0) {
            name = name.substring(0, q);
        }
        if (!name.matches("[A-Za-z0-9_]{1,64}")) {
            throw new IllegalStateException("Tên database không hợp lệ: " + name);
        }
        return name;
    }

    private String serverUrl() {
        int start = url.indexOf("//") + 2;
        int slash = url.indexOf('/', start);
        return url.substring(0, slash + 1);
    }

    private static String withParams(String base) {
        return base + (base.contains("?") ? "&" : "?") + PARAMS;
    }
}
