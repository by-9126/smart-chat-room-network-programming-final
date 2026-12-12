package com.smartchat.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** Bảng rooms và room_members (membership lưu bền; subscription chỉ ở RAM). */
public class RoomDao {

    public record Room(long id, String name) {
    }

    private final ConnectionFactory db;

    public RoomDao(ConnectionFactory db) {
        this.db = db;
    }

    /** Tạo phòng và thêm owner làm thành viên trong cùng một transaction. @return roomId */
    public long createWithOwner(String name, long userId) throws SQLException {
        try (Connection c = db.get()) {
            c.setAutoCommit(false);
            try {
                long roomId;
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO rooms (name, created_by) VALUES (?, ?)", Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, name);
                    ps.setLong(2, userId);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) {
                            throw new SQLException("Không lấy được id phòng");
                        }
                        roomId = keys.getLong(1);
                    }
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO room_members (room_id, user_id) VALUES (?, ?)")) {
                    ps.setLong(1, roomId);
                    ps.setLong(2, userId);
                    ps.executeUpdate();
                }
                c.commit();
                return roomId;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        }
    }

    public List<Room> listRooms() throws SQLException {
        List<Room> rooms = new ArrayList<>();
        try (Connection c = db.get();
             PreparedStatement ps = c.prepareStatement("SELECT id, name FROM rooms ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rooms.add(new Room(rs.getLong("id"), rs.getString("name")));
            }
        }
        return rooms;
    }

    public boolean exists(long roomId) throws SQLException {
        try (Connection c = db.get();
             PreparedStatement ps = c.prepareStatement("SELECT 1 FROM rooms WHERE id = ?")) {
            ps.setLong(1, roomId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /**
     * Idempotent: đã là thành viên thì coi như thành công. Lỗi khác (vd. FK phòng không tồn tại)
     * vẫn được ném ra, không bị nuốt.
     */
    public void join(long roomId, long userId) throws SQLException {
        String sql = "INSERT INTO room_members (room_id, user_id) VALUES (?, ?) "
                + "ON DUPLICATE KEY UPDATE room_id = room_id";
        try (Connection c = db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, roomId);
            ps.setLong(2, userId);
            ps.executeUpdate();
        }
    }

    /** Chỉ xóa membership, không xóa lịch sử. @return true nếu trước đó là thành viên. */
    public boolean leave(long roomId, long userId) throws SQLException {
        try (Connection c = db.get();
             PreparedStatement ps = c.prepareStatement("DELETE FROM room_members WHERE room_id = ? AND user_id = ?")) {
            ps.setLong(1, roomId);
            ps.setLong(2, userId);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean isMember(long roomId, long userId) throws SQLException {
        try (Connection c = db.get();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT 1 FROM room_members WHERE room_id = ? AND user_id = ?")) {
            ps.setLong(1, roomId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }
}
