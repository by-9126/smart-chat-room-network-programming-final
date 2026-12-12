package com.smartchat.dao;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/** Bảng messages. BLOCKED là bản ghi audit, không bao giờ xuất hiện trong history/summary/translate. */
public class MessageDao {

    public record NewMessage(long roomId, Long senderId, String content, String messageType, String status,
                             BigDecimal moderationScore, String moderationSource) {

        /** Tin USER đã duyệt, chưa qua moderation (D1/D2). */
        public static NewMessage userAccepted(long roomId, long senderId, String content) {
            return new NewMessage(roomId, senderId, content, "USER", "ACCEPTED", null, "NONE");
        }
    }

    public record StoredMessage(long id, long roomId, Long senderId, String senderName, String content,
                                String messageType, String status, Instant createdAt) {
    }

    public record HistoryPage(List<StoredMessage> messages, boolean hasMore, Long nextBeforeId) {
    }

    private final ConnectionFactory db;

    public MessageDao(ConnectionFactory db) {
        this.db = db;
    }

    /** @return id vừa sinh (chỉ trả sau khi commit thành công). */
    public long insert(NewMessage m) throws SQLException {
        String sql = "INSERT INTO messages (room_id, sender_id, content, message_type, status, "
                + "moderation_score, moderation_source) VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (Connection c = db.get();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, m.roomId());
            if (m.senderId() == null) {
                ps.setNull(2, Types.BIGINT);
            } else {
                ps.setLong(2, m.senderId());
            }
            ps.setString(3, m.content());
            ps.setString(4, m.messageType());
            ps.setString(5, m.status());
            if (m.moderationScore() == null) {
                ps.setNull(6, Types.DECIMAL);
            } else {
                ps.setBigDecimal(6, m.moderationScore());
            }
            ps.setString(7, m.moderationSource());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("Không lấy được id tin nhắn");
                }
                return keys.getLong(1);
            }
        }
    }

    private static final String SELECT_VISIBLE = "SELECT m.id, m.room_id, m.sender_id, "
            + "CASE WHEN m.message_type='BOT' THEN 'AI Assistant' "
            + "WHEN m.message_type='SYSTEM' THEN 'System' ELSE u.username END AS sender_name, "
            + "m.content, m.message_type, m.status, m.created_at "
            + "FROM messages m LEFT JOIN users u ON u.id = m.sender_id "
            + "WHERE m.room_id = ? AND m.status IN ('ACCEPTED','DEGRADED') ";

    /**
     * Tin hợp lệ mới nhất của phòng, trả theo thứ tự tăng dần.
     *
     * @param beforeId null = trang đầu; ngược lại chỉ lấy tin có id nhỏ hơn
     * @param limit    1..30 (bị kẹp vào khoảng này)
     */
    public HistoryPage history(long roomId, Long beforeId, int limit) throws SQLException {
        int lim = Math.max(1, Math.min(30, limit));
        String sql = SELECT_VISIBLE + (beforeId != null ? "AND m.id < ? " : "") + "ORDER BY m.id DESC LIMIT ?";
        List<StoredMessage> rows = new ArrayList<>();
        try (Connection c = db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            int i = 1;
            ps.setLong(i++, roomId);
            if (beforeId != null) {
                ps.setLong(i++, beforeId);
            }
            ps.setInt(i, lim + 1); // lấy dư 1 bản ghi để biết còn trang trước hay không
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(map(rs));
                }
            }
        }
        boolean hasMore = rows.size() > lim;
        if (hasMore) {
            rows.remove(rows.size() - 1);
        }
        Collections.reverse(rows);
        Long next = rows.isEmpty() ? null : rows.get(0).id();
        return new HistoryPage(rows, hasMore, next);
    }

    /** Dùng cho translate: bắt buộc khớp cả phòng và message, không đọc BLOCKED. */
    public Optional<StoredMessage> findVisibleById(long roomId, long messageId) throws SQLException {
        String sql = SELECT_VISIBLE + "AND m.id = ?";
        try (Connection c = db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, roomId);
            ps.setLong(2, messageId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    private static StoredMessage map(ResultSet rs) throws SQLException {
        long senderRaw = rs.getLong("sender_id");
        Long senderId = rs.wasNull() ? null : senderRaw;
        return new StoredMessage(rs.getLong("id"), rs.getLong("room_id"), senderId, rs.getString("sender_name"),
                rs.getString("content"), rs.getString("message_type"), rs.getString("status"),
                rs.getTimestamp("created_at").toInstant());
    }
}
