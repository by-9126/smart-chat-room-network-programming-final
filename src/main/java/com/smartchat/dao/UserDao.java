package com.smartchat.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Optional;

/** Bảng users. password_hash do tầng security tạo (BCrypt ở D2.1); DAO không biết plaintext. */
public class UserDao {

    public record User(long id, String username, String passwordHash, Instant createdAt) {
    }

    public static class DuplicateUsernameException extends Exception {
        public DuplicateUsernameException(String username) {
            super("Username đã tồn tại: " + username);
        }
    }

    private final ConnectionFactory db;

    public UserDao(ConnectionFactory db) {
        this.db = db;
    }

    /** @return id mới sinh. */
    public long create(String username, String passwordHash) throws SQLException, DuplicateUsernameException {
        String sql = "INSERT INTO users (username, password_hash) VALUES (?, ?)";
        try (Connection c = db.get();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, username);
            ps.setString(2, passwordHash);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("Không lấy được id vừa tạo");
                }
                return keys.getLong(1);
            }
        } catch (SQLIntegrityConstraintViolationException e) {
            throw new DuplicateUsernameException(username);
        }
    }

    public Optional<User> findByUsername(String username) throws SQLException {
        String sql = "SELECT id, username, password_hash, created_at FROM users WHERE username = ?";
        try (Connection c = db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new User(rs.getLong("id"), rs.getString("username"),
                        rs.getString("password_hash"), rs.getTimestamp("created_at").toInstant()));
            }
        }
    }
}
