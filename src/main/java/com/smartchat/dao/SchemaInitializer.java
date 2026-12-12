package com.smartchat.dao;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Tạo database (theo DB_URL) và chạy schema.sql từ classpath. Idempotent. */
public final class SchemaInitializer {

    private SchemaInitializer() {
    }

    public static void init(ConnectionFactory factory) throws SQLException, IOException {
        String db = factory.databaseName();
        try (Connection c = factory.getServerLevel(); Statement st = c.createStatement()) {
            st.executeUpdate("CREATE DATABASE IF NOT EXISTS `" + db
                    + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }
        List<String> statements = loadStatements();
        try (Connection c = factory.get(); Statement st = c.createStatement()) {
            for (String sql : statements) {
                st.executeUpdate(sql);
            }
        }
    }

    static List<String> loadStatements() throws IOException {
        String script;
        try (InputStream in = SchemaInitializer.class.getResourceAsStream("/schema.sql")) {
            if (in == null) {
                throw new IOException("Không tìm thấy schema.sql trong classpath");
            }
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        StringBuilder noComments = new StringBuilder();
        for (String line : script.split("\\R")) {
            if (!line.trim().startsWith("--")) {
                noComments.append(line).append('\n');
            }
        }
        List<String> result = new ArrayList<>();
        for (String s : noComments.toString().split(";")) {
            String t = s.trim();
            String upper = t.toUpperCase(Locale.ROOT);
            // database đã được tạo/chọn theo DB_URL, bỏ CREATE DATABASE và USE trong file
            if (t.isEmpty() || upper.startsWith("CREATE DATABASE") || upper.startsWith("USE ")) {
                continue;
            }
            result.add(t);
        }
        return result;
    }
}
