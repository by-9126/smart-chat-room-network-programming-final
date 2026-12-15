package com.smartchat.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Cấu hình từ biến môi trường, có thể bổ sung bằng file {@code .env} (KEY=VALUE) ở thư mục chạy.
 * Biến môi trường thật luôn thắng file .env. Không bao giờ log giá trị bí mật.
 */
public final class Config {

    private final Map<String, String> values = new HashMap<>();

    private Config() {
    }

    /** Đọc .env (nếu có) rồi chồng biến môi trường lên trên. */
    public static Config load() {
        return load(Path.of(".env"));
    }

    public static Config load(Path envFile) {
        Config c = new Config();
        if (Files.isRegularFile(envFile)) {
            try {
                List<String> lines = Files.readAllLines(envFile, StandardCharsets.UTF_8);
                for (String line : lines) {
                    String t = line.trim();
                    if (t.isEmpty() || t.startsWith("#")) {
                        continue;
                    }
                    int eq = t.indexOf('=');
                    if (eq > 0) {
                        c.values.put(t.substring(0, eq).trim(), t.substring(eq + 1).trim());
                    }
                }
            } catch (IOException e) {
                System.err.println("[Config] Không đọc được " + envFile + ": " + e.getMessage());
            }
        }
        c.values.putAll(System.getenv());
        return c;
    }

    /** Tạo cấu hình từ map (dùng trong test). */
    public static Config of(Map<String, String> map) {
        Config c = new Config();
        c.values.putAll(map);
        return c;
    }

    /** Bản sao có ghi đè một giá trị (dùng trong test). */
    public Config with(String key, String value) {
        Config c = new Config();
        c.values.putAll(values);
        c.values.put(key, value);
        return c;
    }

    public String get(String key, String def) {
        String v = values.get(key);
        return v == null || v.isEmpty() ? def : v;
    }

    public int getInt(String key, int def) {
        try {
            return Integer.parseInt(get(key, String.valueOf(def)).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public boolean getBool(String key, boolean def) {
        return Boolean.parseBoolean(get(key, String.valueOf(def)).trim());
    }

    // ---- các giá trị cấu hình có tên ----

    public int tcpPort() {
        return getInt("TCP_PORT", 9000);
    }

    /** Mặc định chỉ loopback; đặt 0.0.0.0 khi cần demo LAN. */
    public String tcpBindAddress() {
        return get("TCP_BIND", "127.0.0.1");
    }

    public int tcpMaxConnections() {
        return getInt("TCP_MAX_CONNECTIONS", 50);
    }

    public int tcpWorkerThreads() {
        return getInt("TCP_WORKER_THREADS", 64);
    }

    public String wsBindAddress() { return get("WS_BIND", "127.0.0.1"); }
    public int wsPort() { return getInt("WS_PORT", 8081); }
    public String webBindAddress() { return get("WEB_BIND", "127.0.0.1"); }
    public int webPort() { return getInt("WEB_PORT", 8080); }
    public String webRoot() { return get("WEB_ROOT", "web"); }
    public String wsAllowedOrigins() { return get("WS_ALLOWED_ORIGINS", "http://127.0.0.1:8080,http://localhost:8080"); }

    public String aiBaseUrl() { return get("AI_BASE_URL", "http://127.0.0.1:5000"); }
    public String udpMonitorHost() { return get("UDP_MONITOR_HOST", "127.0.0.1"); }
    public int udpMonitorPort() { return getInt("UDP_MONITOR_PORT", 9001); }
    public String heartbeatServerId() { return get("HEARTBEAT_SERVER_ID", ""); }
    public int heartbeatIntervalMs() { return getInt("HEARTBEAT_INTERVAL_MS", 5000); }
    public int heartbeatTimeoutMs() { return getInt("HEARTBEAT_TIMEOUT_MS", 15000); }

    public String dbUrl() {
        return get("DB_URL", "jdbc:mysql://127.0.0.1:3306/smart_chat_db");
    }

    public String dbUser() {
        return get("DB_USER", "root");
    }

    public String dbPassword() {
        return get("DB_PASSWORD", "");
    }

}
