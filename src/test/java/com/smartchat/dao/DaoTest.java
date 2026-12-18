package com.smartchat.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.smartchat.config.Config;
import com.smartchat.dao.MessageDao.HistoryPage;
import com.smartchat.dao.MessageDao.NewMessage;
import com.smartchat.dao.MessageDao.StoredMessage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;

/**
 * T05 (phần Unicode/ID) và DATABASE.md §5. Dùng database riêng smart_chat_test, tự bỏ qua nếu không có MySQL.
 * Cấu hình đọc từ .env / biến môi trường; DB_URL bị ghi đè sang smart_chat_test để không đụng dữ liệu thật.
 */
class DaoTest {

    private static ConnectionFactory db;

    @BeforeAll
    static void connect() {
        Config cfg = Config.load().with("DB_URL", "jdbc:mysql://127.0.0.1:3306/smart_chat_test");
        ConnectionFactory f = new ConnectionFactory(cfg);
        try {
            SchemaInitializer.init(f);
            SchemaInitializer.init(f); // chạy lần hai: phải idempotent
        } catch (Exception e) {
            Assumptions.abort("Không có MySQL cho DaoTest: " + e.getMessage());
        }
        db = f;
    }

    @BeforeEach
    void cleanTables() throws SQLException {
        try (Connection c = db.get(); Statement st = c.createStatement()) {
            st.executeUpdate("DELETE FROM messages");
            st.executeUpdate("DELETE FROM room_members");
            st.executeUpdate("DELETE FROM rooms");
            st.executeUpdate("DELETE FROM users");
        }
    }

    private long newUser(String name) throws Exception {
        return new UserDao(db).create(name, "$2a$12$fakehashfakehashfakehashfakehashfakehashfakehashfa");
    }

    // ---------------------------------------------------------------- users

    @Test
    void createUserReturnsGeneratedIdAndFindsIt() throws Exception {
        UserDao dao = new UserDao(db);
        long id = newUser("alice");
        assertTrue(id > 0);
        var u = dao.findByUsername("alice").orElseThrow();
        assertEquals(id, u.id());
        assertEquals("alice", u.username());
        assertTrue(Duration.between(u.createdAt(), Instant.now()).abs().toMinutes() < 2, "created_at phải là UTC đúng");
        assertTrue(dao.findByUsername("nobody").isEmpty());
    }

    @Test
    void duplicateUsernameIsRejected() throws Exception {
        newUser("alice");
        assertThrows(UserDao.DuplicateUsernameException.class, () -> newUser("alice"));
    }

    @Test
    void sqlInjectionInUsernameIsHarmless() throws Exception {
        newUser("alice");
        assertTrue(new UserDao(db).findByUsername("x' OR '1'='1").isEmpty());
    }

    // ---------------------------------------------------------------- rooms

    @Test
    void createRoomMakesOwnerAMember() throws Exception {
        long u = newUser("alice");
        RoomDao rooms = new RoomDao(db);
        long r = rooms.createWithOwner("Phòng 1", u);
        assertTrue(rooms.isMember(r, u));
        assertEquals(1, rooms.listRooms().size());
        assertEquals("Phòng 1", rooms.listRooms().get(0).name());
    }

    @Test
    void createRoomRollsBackWhenMembershipInsertFails() throws Exception {
        RoomDao rooms = new RoomDao(db);
        // user 999999 không tồn tại: INSERT rooms đã bị FK chặn ngay, không được để lại phòng mồ côi
        assertThrows(SQLException.class, () -> rooms.createWithOwner("ma", 999_999L));
        assertTrue(rooms.listRooms().isEmpty());
    }

    @Test
    void joinIsIdempotentButForeignKeyErrorsAreNotSwallowed() throws Exception {
        long owner = newUser("alice");
        long bob = newUser("bob");
        RoomDao rooms = new RoomDao(db);
        long r = rooms.createWithOwner("room", owner);
        rooms.join(r, bob);
        rooms.join(r, bob); // lần hai không lỗi
        assertTrue(rooms.isMember(r, bob));
        assertThrows(SQLException.class, () -> rooms.join(424_242L, bob)); // phòng không tồn tại
        assertFalse(rooms.exists(424_242L));
    }

    @Test
    void leaveRemovesMembershipButKeepsHistory() throws Exception {
        long owner = newUser("alice");
        long bob = newUser("bob");
        RoomDao rooms = new RoomDao(db);
        MessageDao msgs = new MessageDao(db);
        long r = rooms.createWithOwner("room", owner);
        rooms.join(r, bob);
        msgs.insert(NewMessage.userAccepted(r, bob, "tin của bob"));

        assertTrue(rooms.leave(r, bob));
        assertFalse(rooms.isMember(r, bob));
        assertFalse(rooms.leave(r, bob));
        assertEquals(1, msgs.history(r, null, 30).messages().size());
    }

    // ------------------------------------------------------------- messages

    @Test
    void unicodeContentSurvivesRoundTrip() throws Exception {
        long u = newUser("alice");
        long r = new RoomDao(db).createWithOwner("room", u);
        MessageDao msgs = new MessageDao(db);
        String content = "Tiếng Việt có dấu: ắ ề ổ ữ ự — emoji 😀🚀 — \"quote\" 'single' \\ backslash\nxuống dòng";
        long id = msgs.insert(NewMessage.userAccepted(r, u, content));
        assertTrue(id > 0);

        StoredMessage m = msgs.findVisibleById(r, id).orElseThrow();
        assertEquals(content, m.content());
        assertEquals("alice", m.senderName());
        assertEquals("USER", m.messageType());
        assertEquals("ACCEPTED", m.status());
    }

    @Test
    void generatedIdsIncrease() throws Exception {
        long u = newUser("alice");
        long r = new RoomDao(db).createWithOwner("room", u);
        MessageDao msgs = new MessageDao(db);
        long a = msgs.insert(NewMessage.userAccepted(r, u, "1"));
        long b = msgs.insert(NewMessage.userAccepted(r, u, "2"));
        assertTrue(b > a);
    }

    @Test
    void historyExcludesBlockedAndIsolatesRooms() throws Exception {
        long u = newUser("alice");
        RoomDao rooms = new RoomDao(db);
        MessageDao msgs = new MessageDao(db);
        long r1 = rooms.createWithOwner("r1", u);
        long r2 = rooms.createWithOwner("r2", u);

        msgs.insert(NewMessage.userAccepted(r1, u, "ok-1"));
        long blocked = msgs.insert(new NewMessage(r1, u, "xấu", "USER", "BLOCKED", new BigDecimal("0.97000"), "ML"));
        msgs.insert(new NewMessage(r1, u, "degraded", "USER", "DEGRADED", null, "RULE"));
        msgs.insert(NewMessage.userAccepted(r2, u, "phòng khác"));

        HistoryPage page = msgs.history(r1, null, 30);
        assertEquals(2, page.messages().size());
        assertEquals("ok-1", page.messages().get(0).content());
        assertEquals("degraded", page.messages().get(1).content());
        assertTrue(msgs.findVisibleById(r1, blocked).isEmpty(), "BLOCKED không được đọc qua findVisibleById");
        assertTrue(msgs.findVisibleById(r2, page.messages().get(0).id()).isEmpty(), "sai phòng không được đọc");
    }

    @Test
    void historyPaginatesNewestFirstReturnedAscending() throws Exception {
        long u = newUser("alice");
        long r = new RoomDao(db).createWithOwner("room", u);
        MessageDao msgs = new MessageDao(db);
        for (int i = 1; i <= 7; i++) {
            msgs.insert(NewMessage.userAccepted(r, u, "m" + i));
        }
        HistoryPage p1 = msgs.history(r, null, 3);
        assertEquals("m5", p1.messages().get(0).content());
        assertEquals("m7", p1.messages().get(2).content());
        assertTrue(p1.hasMore());
        assertEquals(p1.messages().get(0).id(), p1.nextBeforeId());

        HistoryPage p2 = msgs.history(r, p1.nextBeforeId(), 3);
        assertEquals("m2", p2.messages().get(0).content());
        assertEquals("m4", p2.messages().get(2).content());
        assertTrue(p2.hasMore());

        HistoryPage p3 = msgs.history(r, p2.nextBeforeId(), 3);
        assertEquals(1, p3.messages().size());
        assertEquals("m1", p3.messages().get(0).content());
        assertFalse(p3.hasMore());
    }

    @Test
    void botMessageHasNullSenderAndFixedName() throws Exception {
        long u = newUser("alice");
        long r = new RoomDao(db).createWithOwner("room", u);
        MessageDao msgs = new MessageDao(db);
        long id = msgs.insert(new NewMessage(r, null, "Xin chào, tôi là bot", "BOT", "ACCEPTED", null, "NONE"));
        StoredMessage m = msgs.findVisibleById(r, id).orElseThrow();
        assertNull(m.senderId());
        assertEquals("AI Assistant", m.senderName());
    }

    @Test
    void messageForMissingRoomViolatesForeignKey() {
        assertThrows(SQLException.class, () -> new MessageDao(db).insert(
                NewMessage.userAccepted(31_337L, 1L, "mồ côi")));
    }
}
