package com.smartchat.core;

import com.smartchat.ai.AiClient;
import com.smartchat.ai.AssistantClient;
import com.smartchat.ai.ModerationClient;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.smartchat.config.Config;
import com.smartchat.dao.MessageDao;
import com.smartchat.dao.RoomDao;
import com.smartchat.dao.UserDao;
import com.smartchat.protocol.Envelope;
import com.smartchat.protocol.ErrorCodes;
import com.smartchat.protocol.MessageType;
import com.smartchat.security.PasswordHasher;
import com.smartchat.security.RateLimiter;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Shared business core used by TCP and WebSocket transports. */
public class ChatService {
    public static final int MAX_CONTENT_BYTES = 4 * 1024;
    private static final Pattern USERNAME_RE = Pattern.compile("^[a-z0-9_]{3,32}$");
    private static final int BCRYPT_COST = 12;

    private final SessionRegistry sessions;
    private final BroadcastManager broadcast;
    private final UserDao users;
    private final RoomDao roomDao;
    private final MessageDao messages;
    private final PasswordHasher passwords;
    private final RateLimiter authLimiter;
    private final RateLimiter registerLimiter;
    private final RoomService rooms;
    private final ModerationClient moderation;
    private final AssistantClient assistant;
    private final LocalModerationRules localRules;
    private final ThreadPoolExecutor messageWorkers;
    private final ThreadPoolExecutor roomDispatcher;
    private final RoomSerialQueue roomQueue;
    private final RateLimiter chatLimiter;
    private final RateLimiter assistantLimiter;
    private final AtomicLong processedMessages = new AtomicLong();
    private final AtomicLong blockedMessages = new AtomicLong();

    public ChatService(SessionRegistry sessions, BroadcastManager broadcast, UserDao users,
                       RoomDao roomDao, MessageDao messages) {
        this(sessions, broadcast, users, roomDao, messages, BCRYPT_COST);
    }

    /** Cost injection keeps protocol tests quick; production uses the default BCrypt cost of 12. */
    public ChatService(SessionRegistry sessions, BroadcastManager broadcast, UserDao users,
                       RoomDao roomDao, MessageDao messages, int bcryptCost) {
        this(sessions, broadcast, users, roomDao, messages, bcryptCost, 5, 3, Duration.ofMinutes(1));
    }

    /** Rate-limit injection lets transport tests share loopback without weakening production defaults. */
    public ChatService(SessionRegistry sessions, BroadcastManager broadcast, UserDao users,
                       RoomDao roomDao, MessageDao messages, int bcryptCost,
                       int authAttempts, int registrations, Duration rateWindow) {
        this(sessions, broadcast, users, roomDao, messages, bcryptCost, authAttempts, registrations,
                rateWindow, Config.load(), new AiClient(Config.load()));
    }

    public ChatService(SessionRegistry sessions, BroadcastManager broadcast, UserDao users,
                       RoomDao roomDao, MessageDao messages, int bcryptCost,
                       int authAttempts, int registrations, Duration rateWindow,
                       Config config, ModerationClient moderation) {
        this(sessions, broadcast, users, roomDao, messages, bcryptCost, authAttempts, registrations,
                rateWindow, config, moderation, moderation instanceof AssistantClient client ? client : null);
    }

    public ChatService(SessionRegistry sessions, BroadcastManager broadcast, UserDao users,
                       RoomDao roomDao, MessageDao messages, int bcryptCost,
                       int authAttempts, int registrations, Duration rateWindow,
                       Config config, ModerationClient moderation, AssistantClient assistant) {
        this.sessions = sessions;
        this.broadcast = broadcast;
        this.users = users;
        this.roomDao = roomDao;
        this.messages = messages;
        this.passwords = new PasswordHasher(bcryptCost);
        this.authLimiter = new RateLimiter(authAttempts, rateWindow);
        this.registerLimiter = new RateLimiter(registrations, rateWindow);
        this.rooms = new RoomService(roomDao, broadcast, sessions);
        this.moderation = moderation;
        this.assistant = assistant;
        this.localRules = new LocalModerationRules(config);
        this.chatLimiter = new RateLimiter(Math.max(1, config.getInt("CHAT_MAX_MESSAGES", 5)),
                Duration.ofMillis(Math.max(100, config.getInt("CHAT_RATE_WINDOW_MS", 10_000))));
        this.assistantLimiter = new RateLimiter(Math.max(1, config.getInt("AI_USER_REQUESTS_PER_MINUTE", 3)),
                Duration.ofMinutes(1));
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "chat-message-" + System.nanoTime());
            t.setDaemon(true);
            return t;
        };
        int workers = Math.max(1, config.getInt("CHAT_MESSAGE_WORKERS", 4));
        int capacity = Math.max(1, config.getInt("CHAT_MESSAGE_QUEUE_CAPACITY", 128));
        this.messageWorkers = new ThreadPoolExecutor(workers, workers, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(capacity), factory, new ThreadPoolExecutor.AbortPolicy());
        this.roomDispatcher = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(capacity), factory, new ThreadPoolExecutor.AbortPolicy());
        this.roomQueue = new RoomSerialQueue(roomDispatcher, capacity);
    }

    public void handle(ClientConnection conn, Envelope req) {
        try {
            dispatch(conn, req);
        } catch (SQLException e) {
            System.err.println("[ChatService] DB error for " + req.type() + ": " + e.getClass().getSimpleName());
            conn.send(Envelope.error(req.requestId(), req.roomId(), ErrorCodes.DB_UNAVAILABLE,
                    "Cơ sở dữ liệu hiện không khả dụng.", true));
        } catch (RuntimeException e) {
            System.err.println("[ChatService] Request error " + req.type() + ": " + e.getClass().getSimpleName());
            conn.send(Envelope.error(req.requestId(), req.roomId(), ErrorCodes.INTERNAL_ERROR,
                    "Lỗi nội bộ.", false));
        }
    }

    private void dispatch(ClientConnection conn, Envelope req) throws SQLException {
        switch (req.type()) {
            case PING -> conn.send(Envelope.response(MessageType.PONG, req.requestId(), null, null));
            case REGISTER -> register(conn, req);
            case AUTH -> authenticate(conn, req);
            default -> {
                Optional<Session> current = sessions.find(conn);
                if (current.isEmpty()) {
                    conn.send(Envelope.error(req.requestId(), req.roomId(), ErrorCodes.AUTH_REQUIRED,
                            "Cần đăng nhập trước.", false));
                    return;
                }
                Session session = current.get();
                switch (req.type()) {
                    case LIST_ROOMS -> listRooms(conn, req);
                    case CREATE_ROOM -> createRoom(conn, req, session);
                    case JOIN_ROOM -> joinRoom(conn, req, session);
                    case LEAVE_ROOM -> leaveRoom(conn, req, session);
                    case CHAT -> chat(conn, req, session);
                    case HISTORY -> history(conn, req, session);
                    case ONLINE_USERS -> onlineUsers(conn, req, session);
                    case SUMMARY -> summary(conn, req, session);
                    case TRANSLATE -> translate(conn, req, session);
                    case LOGOUT -> {
                        onDisconnect(conn);
                        conn.send(Envelope.ack(req.requestId(), null, null));
                    }
                    default -> error(conn, req, ErrorCodes.INVALID_REQUEST, "Lệnh chưa được hỗ trợ.", false);
                }
            }
        }
    }

    public void onDisconnect(ClientConnection conn) {
        broadcast.unsubscribeAll(conn);
        sessions.unbind(conn);
    }

    public long processedMessageCount() { return processedMessages.get(); }
    public long blockedMessageCount() { return blockedMessages.get(); }
    public int activeRoomCount() { return broadcast.activeRoomCount(); }

    public void close() {
        roomQueue.close();
        roomDispatcher.shutdownNow();
        messageWorkers.shutdownNow();
    }

    private void register(ClientConnection conn, Envelope req) throws SQLException {
        if (!allowAuth(conn, req, registerLimiter)) return;
        String username = canonicalUsername(req.payloadString("username"));
        String password = req.payloadString("password");
        if (username == null || !PasswordHasher.isValidPassword(password)) {
            error(conn, req, ErrorCodes.INVALID_REQUEST,
                    "Username cần 3–32 ký tự a-z, 0-9 hoặc _; mật khẩu cần 8–64 byte UTF-8.", false);
            return;
        }
        try {
            users.create(username, passwords.hash(password));
            conn.send(Envelope.ack(req.requestId(), null, null));
        } catch (UserDao.DuplicateUsernameException e) {
            error(conn, req, ErrorCodes.USERNAME_EXISTS, "Tên người dùng đã tồn tại.", false);
        }
    }

    private void authenticate(ClientConnection conn, Envelope req) throws SQLException {
        if (sessions.find(conn).isPresent()) {
            error(conn, req, ErrorCodes.INVALID_REQUEST, "Kết nối đã đăng nhập.", false);
            return;
        }
        if (!allowAuth(conn, req, authLimiter)) return;
        String username = canonicalUsername(req.payloadString("username"));
        String password = req.payloadString("password");
        if (username == null || password == null || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            error(conn, req, ErrorCodes.AUTH_FAILED, "Tên người dùng hoặc mật khẩu không đúng.", false);
            return;
        }
        Optional<UserDao.User> user = users.findByUsername(username);
        boolean valid = user.map(u -> passwords.verify(password, u.passwordHash())).orElseGet(() -> {
            passwords.burnTime(password);
            return false;
        });
        if (!valid) {
            error(conn, req, ErrorCodes.AUTH_FAILED, "Tên người dùng hoặc mật khẩu không đúng.", false);
            return;
        }
        Session session = new Session(user.get().id(), user.get().username());
        sessions.bind(conn, session);
        JsonObject payload = new JsonObject();
        payload.addProperty("userId", session.userId());
        payload.addProperty("username", session.username());
        conn.send(Envelope.ack(req.requestId(), null, payload));
    }

    private boolean allowAuth(ClientConnection conn, Envelope req, RateLimiter limiter) {
        if (limiter.tryAcquire(conn.remoteAddress())) return true;
        error(conn, req, ErrorCodes.RATE_LIMITED, "Thử lại sau vài phút.", true);
        return false;
    }

    private static String canonicalUsername(String username) {
        if (username == null) return null;
        String canonical = username.toLowerCase(Locale.ROOT);
        return USERNAME_RE.matcher(canonical).matches() ? canonical : null;
    }

    private void listRooms(ClientConnection conn, Envelope req) throws SQLException {
        JsonArray list = new JsonArray();
        for (RoomDao.Room room : roomDao.listRooms()) {
            JsonObject item = new JsonObject();
            item.addProperty("roomId", room.id());
            item.addProperty("name", room.name());
            list.add(item);
        }
        JsonObject payload = new JsonObject();
        payload.add("rooms", list);
        conn.send(Envelope.response(MessageType.ROOMS, req.requestId(), null, payload));
    }

    private void createRoom(ClientConnection conn, Envelope req, Session session) throws SQLException {
        String name = req.payloadString("name");
        if (name == null || name.strip().isEmpty() || name.strip().length() > 64) {
            error(conn, req, ErrorCodes.INVALID_REQUEST, "Tên phòng cần từ 1 đến 64 ký tự.", false);
            return;
        }
        long id = rooms.create(name.strip(), session);
        broadcast.subscribe(id, conn);
        JsonObject payload = new JsonObject(); payload.addProperty("roomId", id);
        conn.send(Envelope.ack(req.requestId(), id, payload));
    }

    private void joinRoom(ClientConnection conn, Envelope req, Session session) {
        if (req.roomId() == null) {
            error(conn, req, ErrorCodes.INVALID_REQUEST, "Thiếu roomId.", false); return;
        }
        enqueueRoomAction(conn, req, () -> {
            if (!rooms.join(req.roomId(), conn, session)) {
                error(conn, req, ErrorCodes.ROOM_NOT_FOUND, "Phòng không tồn tại.", false); return;
            }
            conn.send(Envelope.ack(req.requestId(), req.roomId(), null));
        });
    }

    private void leaveRoom(ClientConnection conn, Envelope req, Session session) {
        if (req.roomId() == null) {
            error(conn, req, ErrorCodes.INVALID_REQUEST, "Thiếu roomId.", false); return;
        }
        enqueueRoomAction(conn, req, () -> {
            if (!rooms.leave(req.roomId(), conn, session)) {
                error(conn, req, ErrorCodes.ROOM_NOT_FOUND, "Phòng không tồn tại.", false); return;
            }
            conn.send(Envelope.ack(req.requestId(), req.roomId(), null));
        });
    }

    private void enqueueRoomAction(ClientConnection conn, Envelope req, ThrowingRunnable action) {
        if (!roomQueue.submit(req.roomId(), () -> runDatabaseTask(action).handle((ignored, failure) -> {
            if (failure != null) {
                Throwable cause = failure;
                while ((cause instanceof java.util.concurrent.CompletionException
                        || cause instanceof java.util.concurrent.ExecutionException) && cause.getCause() != null) {
                    cause = cause.getCause();
                }
                if (cause instanceof SQLException) sendDatabaseError(conn, req, cause);
                else if (cause instanceof java.util.concurrent.RejectedExecutionException)
                    error(conn, req, ErrorCodes.SERVER_BUSY, "Server đang quá tải, hãy thử lại.", true);
                else error(conn, req, ErrorCodes.INTERNAL_ERROR, "Không xử lý được thao tác phòng.", true);
            }
            return null;
        }))) {
            error(conn, req, ErrorCodes.SERVER_BUSY, "Hàng đợi phòng đã đầy.", true);
        }
    }

    private void chat(ClientConnection conn, Envelope req, Session session) {
        if (req.roomId() == null) {
            error(conn, req, ErrorCodes.INVALID_REQUEST, "Thiếu roomId.", false); return;
        }
        String content = req.payloadString("content");
        if (content == null || content.isBlank() || content.strip().getBytes(StandardCharsets.UTF_8).length > MAX_CONTENT_BYTES) {
            error(conn, req, ErrorCodes.INVALID_REQUEST, "Nội dung cần từ 1 đến 4096 byte UTF-8.", false); return;
        }
        if (!chatLimiter.tryAcquire(Long.toString(session.userId()))) {
            error(conn, req, ErrorCodes.RATE_LIMITED, "Bạn đang gửi tin quá nhanh.", true); return;
        }
        String clean = content.strip();
        if (!roomQueue.submit(req.roomId(), () -> processChat(conn, req, session, clean))) {
            error(conn, req, ErrorCodes.SERVER_BUSY, "Hàng đợi xử lý tin nhắn đã đầy.", true);
        }
    }

    private CompletionStage<?> processChat(ClientConnection conn, Envelope req, Session session, String content) {
        return runDatabaseCall(() -> authorizedRoom(conn, req, session)).thenCompose(authorized -> {
                    if (!authorized) return CompletableFuture.completedFuture(null);
                    CompletionStage<ModerationDecision> decision = moderation.moderate(content).handle((result, failure) -> {
                        if (failure == null) {
                            return new ModerationDecision(result.toxic() ? "BLOCKED" : "ACCEPTED", "ML",
                                    BigDecimal.valueOf(result.confidence()), null);
                        }
                        String code = AiClient.errorCode(failure);
                        if (ErrorCodes.SERVER_BUSY.equals(code)) {
                            return new ModerationDecision("OVERLOAD", "NONE", null, code);
                        }
                        boolean blocked = localRules.blocks(content);
                        return new ModerationDecision(blocked ? "BLOCKED" : "DEGRADED", "RULE", null, code);
                    });
                    return decision.thenCompose(result -> {
                        if (result.status().equals("OVERLOAD")) {
                            error(conn, req, ErrorCodes.SERVER_BUSY, "Dịch vụ kiểm duyệt đang quá tải.", true);
                            return CompletableFuture.completedFuture(null);
                        }
                        return runDatabaseTask(() -> persistModeratedMessage(conn, req, session, content, result));
                    });
                })
                .handle((ignored, failure) -> {
                    if (failure != null) {
                        Throwable cause = failure;
                        while ((cause instanceof java.util.concurrent.CompletionException
                                || cause instanceof java.util.concurrent.ExecutionException) && cause.getCause() != null) {
                            cause = cause.getCause();
                        }
                        if (cause instanceof SQLException) sendDatabaseError(conn, req, cause);
                        else if (cause instanceof java.util.concurrent.RejectedExecutionException)
                            error(conn, req, ErrorCodes.SERVER_BUSY, "Server đang quá tải, hãy thử lại.", true);
                        else {
                            System.err.println("[ChatService] Message pipeline failed: " + cause.getClass().getSimpleName());
                            error(conn, req, ErrorCodes.INTERNAL_ERROR, "Không xử lý được tin nhắn.", true);
                        }
                    }
                    return null;
                });
    }

    private CompletableFuture<Void> runDatabaseTask(ThrowingRunnable task) {
        return runDatabaseCall(() -> { task.run(); return null; });
    }

    private <T> CompletableFuture<T> runDatabaseCall(Callable<T> task) {
        CompletableFuture<T> result = new CompletableFuture<>();
        try {
            messageWorkers.execute(() -> {
                try { result.complete(task.call()); }
                catch (Throwable e) { result.completeExceptionally(e); }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            result.completeExceptionally(e);
        }
        return result;
    }

    private void persistModeratedMessage(ClientConnection conn, Envelope req, Session session,
                                         String content, ModerationDecision decision) throws SQLException {
        // Revalidate after the asynchronous AI round-trip. JOIN/LEAVE share this room's serial queue.
        if (!authorizedRoom(conn, req, session)) return;
        long id = messages.insert(new MessageDao.NewMessage(req.roomId(), session.userId(), content,
                "USER", decision.status(), decision.score(), decision.source()));
        processedMessages.incrementAndGet();
        if (decision.status().equals("BLOCKED")) {
            blockedMessages.incrementAndGet();
            String reason = decision.source().equals("ML") ? "Tin nhắn bị bộ lọc nội dung chặn." :
                    "Tin nhắn bị quy tắc dự phòng chặn khi dịch vụ AI không khả dụng.";
            error(conn, req, ErrorCodes.MESSAGE_BLOCKED, reason, false);
            return;
        }
        JsonObject body = new JsonObject();
        body.addProperty("messageId", id); body.addProperty("senderId", session.userId());
        body.addProperty("senderName", session.username()); body.addProperty("messageType", "USER");
        body.addProperty("content", content); body.addProperty("status", decision.status());
        body.addProperty("createdAt", java.time.Instant.now().toString());
        JsonObject ack = new JsonObject(); ack.addProperty("messageId", id);
        conn.send(Envelope.ack(req.requestId(), req.roomId(), ack));
        broadcast.broadcast(req.roomId(), Envelope.event(MessageType.MESSAGE, req.roomId(), body));
        if (content.regionMatches(true, 0, "@bot", 0, 4)
                && (content.length() == 4 || Character.isWhitespace(content.charAt(4)))) {
            String question = content.substring(4).strip();
            if (question.isEmpty()) {
                sendSystemNotice(conn, req.roomId(), "BOT_INVALID_REQUEST", "Sau @bot hãy nhập câu hỏi.");
            } else {
                requestBotReply(conn, req, session, question);
            }
        }
        if (decision.status().equals("DEGRADED")) {
            sendSystemNotice(conn, req.roomId(), "MODERATION_DEGRADED",
                    "Dịch vụ AI không phản hồi; tin nhắn đã qua kiểm tra dự phòng. (" + decision.failureCode() + ")");
        }
    }

    private void requestBotReply(ClientConnection requester, Envelope req, Session session, String question) {
        if (!assistantLimiter.tryAcquire(Long.toString(session.userId()))) {
            sendSystemNotice(requester, req.roomId(), ErrorCodes.RATE_LIMITED, "Bạn đã dùng hết lượt yêu cầu AI trong phút này.");
            return;
        }
        if (assistant == null) {
            sendSystemNotice(requester, req.roomId(), ErrorCodes.AI_UNAVAILABLE, "Trợ lý AI chưa được cấu hình.");
            return;
        }
        try {
            assistant.bot(question).whenComplete((text, failure) -> {
                if (failure != null) {
                    sendSystemNotice(requester, req.roomId(), AiClient.errorCode(failure),
                            "Trợ lý AI hiện không thể trả lời.");
                    return;
                }
                runDatabaseTask(() -> persistBotReply(req.roomId(), text)).whenComplete((ignored, dbFailure) -> {
                    if (dbFailure != null) {
                        Throwable cause = unwrap(dbFailure);
                        if (cause instanceof SQLException) sendDatabaseError(requester, req, cause);
                        else sendSystemNotice(requester, req.roomId(), ErrorCodes.AI_UNAVAILABLE,
                                "Không lưu được phản hồi của trợ lý AI.");
                    }
                });
            });
        } catch (RuntimeException e) {
            sendSystemNotice(requester, req.roomId(), ErrorCodes.AI_UNAVAILABLE, "Trợ lý AI hiện không khả dụng.");
        }
    }

    private void persistBotReply(long roomId, String text) throws SQLException {
        String reply = text == null ? "" : text.strip();
        if (reply.isEmpty() || reply.getBytes(StandardCharsets.UTF_8).length > MAX_CONTENT_BYTES) {
            throw new IllegalArgumentException("bot response is empty or too long");
        }
        long id = messages.insert(new MessageDao.NewMessage(roomId, null, reply, "BOT", "ACCEPTED", null, "NONE"));
        processedMessages.incrementAndGet();
        JsonObject body = new JsonObject();
        body.addProperty("messageId", id); body.add("senderId", com.google.gson.JsonNull.INSTANCE);
        body.addProperty("senderName", "AI Assistant"); body.addProperty("messageType", "BOT");
        body.addProperty("content", reply); body.addProperty("status", "ACCEPTED");
        body.addProperty("createdAt", java.time.Instant.now().toString());
        broadcast.broadcast(roomId, Envelope.event(MessageType.MESSAGE, roomId, body));
    }

    private static void sendSystemNotice(ClientConnection conn, long roomId, String code, String text) {
        JsonObject notice = new JsonObject(); notice.addProperty("code", code); notice.addProperty("text", text);
        conn.send(Envelope.event(MessageType.SYSTEM, roomId, notice));
    }

    private void sendDatabaseError(ClientConnection conn, Envelope req, Throwable e) {
        System.err.println("[ChatService] DB error processing CHAT: " + e.getClass().getSimpleName());
        conn.send(Envelope.error(req.requestId(), req.roomId(), ErrorCodes.DB_UNAVAILABLE,
                "Cơ sở dữ liệu hiện không khả dụng.", true));
    }

    private record ModerationDecision(String status, String source, BigDecimal score, String failureCode) { }
    @FunctionalInterface private interface ThrowingRunnable { void run() throws Exception; }

    private void history(ClientConnection conn, Envelope req, Session session) throws SQLException {
        if (!authorizedRoom(conn, req, session)) return;
        int limit = req.payload().has("limit") ? req.payload().get("limit").getAsInt() : 30;
        if (limit < 1 || limit > 30) { error(conn, req, ErrorCodes.INVALID_REQUEST, "limit cần từ 1 đến 30.", false); return; }
        Long before = req.payload().has("beforeId") && !req.payload().get("beforeId").isJsonNull()
                ? req.payload().get("beforeId").getAsLong() : null;
        MessageDao.HistoryPage page = messages.history(req.roomId(), before, limit);
        JsonArray rows = new JsonArray();
        for (MessageDao.StoredMessage m : page.messages()) {
            JsonObject item = new JsonObject(); item.addProperty("messageId", m.id()); item.addProperty("senderId", m.senderId());
            item.addProperty("senderName", m.senderName()); item.addProperty("messageType", m.messageType());
            item.addProperty("content", m.content()); item.addProperty("status", m.status()); item.addProperty("createdAt", m.createdAt().toString());
            rows.add(item);
        }
        JsonObject payload = new JsonObject(); payload.add("messages", rows); payload.addProperty("hasMore", page.hasMore());
        if (page.nextBeforeId() == null) payload.add("nextBeforeId", null); else payload.addProperty("nextBeforeId", page.nextBeforeId());
        conn.send(Envelope.response(MessageType.HISTORY, req.requestId(), req.roomId(), payload));
    }

    private void onlineUsers(ClientConnection conn, Envelope req, Session session) throws SQLException {
        if (!authorizedRoom(conn, req, session)) return;
        JsonArray list = new JsonArray();
        sessions.onlineUsers(req.roomId(), broadcast.subscribers(req.roomId())).forEach((id, username) -> {
            JsonObject user = new JsonObject(); user.addProperty("userId", id); user.addProperty("username", username); list.add(user);
        });
        JsonObject payload = new JsonObject(); payload.add("users", list);
        conn.send(Envelope.response(MessageType.ONLINE_USERS, req.requestId(), req.roomId(), payload));
    }

    private void summary(ClientConnection conn, Envelope req, Session session) {
        if (req.roomId() == null) {
            error(conn, req, ErrorCodes.INVALID_REQUEST, "Thiếu roomId.", false); return;
        }
        if (!assistantLimiter.tryAcquire(Long.toString(session.userId()))) {
            error(conn, req, ErrorCodes.RATE_LIMITED, "Bạn đã dùng hết lượt yêu cầu AI trong phút này.", true); return;
        }
        runDatabaseCall(() -> {
            if (!authorizedRoom(conn, req, session)) return null;
            return summaryInput(messages.history(req.roomId(), null, 30).messages());
        }).whenComplete((history, failure) -> {
            if (failure != null) { handlePrivateFailure(conn, req, session, failure); return; }
            if (history == null) return;
            if (history.isEmpty()) {
                runDatabaseTask(() -> {
                    if (!isStillAuthorized(conn, req.roomId(), session)) return;
                    JsonObject payload = new JsonObject(); payload.addProperty("text", "Phòng chưa có tin nhắn hợp lệ để tóm tắt.");
                    conn.send(Envelope.response(MessageType.SUMMARY_RESULT, req.requestId(), req.roomId(), payload));
                }).whenComplete((ignored, dbFailure) -> {
                    if (dbFailure != null) handlePrivateFailure(conn, req, session, dbFailure);
                });
                return;
            }
            if (assistant == null) {
                sendPrivateAiError(conn, req, session, ErrorCodes.AI_UNAVAILABLE, "Trợ lý AI chưa được cấu hình.");
                return;
            }
            try {
                assistant.summary(history).whenComplete((text, aiFailure) -> {
                    if (aiFailure != null) {
                        sendPrivateAiError(conn, req, session, AiClient.errorCode(aiFailure), "Không thể tóm tắt phòng chat.");
                        return;
                    }
                    runDatabaseTask(() -> {
                        if (!isStillAuthorized(conn, req.roomId(), session)) return;
                        JsonObject payload = new JsonObject(); payload.addProperty("text", text);
                        conn.send(Envelope.response(MessageType.SUMMARY_RESULT, req.requestId(), req.roomId(), payload));
                    }).whenComplete((ignored, dbFailure) -> {
                        if (dbFailure != null) handlePrivateFailure(conn, req, session, dbFailure);
                    });
                });
            } catch (RuntimeException e) {
                sendPrivateAiError(conn, req, session, ErrorCodes.AI_UNAVAILABLE, "Không thể tóm tắt phòng chat.");
            }
        });
    }

    private static java.util.List<AssistantClient.ChatMessage> summaryInput(java.util.List<MessageDao.StoredMessage> rows) {
        java.util.ArrayDeque<AssistantClient.ChatMessage> selected = new java.util.ArrayDeque<>();
        int remaining = 12_000;
        for (int i = rows.size() - 1; i >= 0 && remaining > 0; i--) {
            MessageDao.StoredMessage row = rows.get(i);
            String sender = row.senderName() == null ? "Unknown" : row.senderName();
            int available = remaining - sender.length();
            if (available <= 0) break;
            String content = row.content();
            if (content.length() > available) content = content.substring(0, available);
            selected.addFirst(new AssistantClient.ChatMessage(sender, content));
            remaining -= sender.length() + content.length();
        }
        return java.util.List.copyOf(selected);
    }

    private void translate(ClientConnection conn, Envelope req, Session session) {
        if (req.roomId() == null) {
            error(conn, req, ErrorCodes.INVALID_REQUEST, "Thiếu roomId.", false); return;
        }
        String target = req.payloadString("targetLanguage");
        if (!"vi".equals(target) && !"en".equals(target)) {
            error(conn, req, ErrorCodes.INVALID_REQUEST, "targetLanguage cần là vi hoặc en.", false); return;
        }
        if (!req.payload().has("messageId") || !req.payload().get("messageId").isJsonPrimitive()
                || !req.payload().getAsJsonPrimitive("messageId").isNumber()) {
            error(conn, req, ErrorCodes.INVALID_REQUEST, "Thiếu messageId hợp lệ.", false); return;
        }
        long messageId = req.payload().get("messageId").getAsLong();
        if (messageId < 1) {
            error(conn, req, ErrorCodes.INVALID_REQUEST, "messageId phải lớn hơn 0.", false); return;
        }
        if (!assistantLimiter.tryAcquire(Long.toString(session.userId()))) {
            error(conn, req, ErrorCodes.RATE_LIMITED, "Bạn đã dùng hết lượt yêu cầu AI trong phút này.", true); return;
        }
        runDatabaseCall(() -> {
            if (!authorizedRoom(conn, req, session)) return null;
            return messages.findVisibleById(req.roomId(), messageId).orElse(null);
        }).whenComplete((message, failure) -> {
            if (failure != null) { handlePrivateFailure(conn, req, session, failure); return; }
            if (message == null) {
                if (isStillAuthorizedQuiet(conn, req.roomId(), session))
                    error(conn, req, ErrorCodes.INVALID_REQUEST, "Tin nhắn không có trong phòng này.", false);
                return;
            }
            if (assistant == null) {
                sendPrivateAiError(conn, req, session, ErrorCodes.AI_UNAVAILABLE, "Trợ lý AI chưa được cấu hình.");
                return;
            }
            try {
                assistant.translate(message.content(), target).whenComplete((text, aiFailure) -> {
                    if (aiFailure != null) {
                        sendPrivateAiError(conn, req, session, AiClient.errorCode(aiFailure), "Không thể dịch tin nhắn.");
                        return;
                    }
                    runDatabaseTask(() -> {
                        if (!isStillAuthorized(conn, req.roomId(), session)) return;
                        JsonObject payload = new JsonObject(); payload.addProperty("messageId", messageId);
                        payload.addProperty("targetLanguage", target); payload.addProperty("text", text);
                        conn.send(Envelope.response(MessageType.TRANSLATION, req.requestId(), req.roomId(), payload));
                    }).whenComplete((ignored, dbFailure) -> {
                        if (dbFailure != null) handlePrivateFailure(conn, req, session, dbFailure);
                    });
                });
            } catch (RuntimeException e) {
                sendPrivateAiError(conn, req, session, ErrorCodes.AI_UNAVAILABLE, "Không thể dịch tin nhắn.");
            }
        });
    }

    private boolean isStillAuthorized(ClientConnection conn, long roomId, Session session) throws SQLException {
        return sessions.find(conn).filter(s -> s.userId() == session.userId()).isPresent()
                && rooms.isMember(roomId, session.userId()) && broadcast.isSubscribed(roomId, conn);
    }

    private boolean isStillAuthorizedQuiet(ClientConnection conn, long roomId, Session session) {
        try { return isStillAuthorized(conn, roomId, session); }
        catch (SQLException e) { return false; }
    }

    private void sendPrivateAiError(ClientConnection conn, Envelope req, Session session, String code, String message) {
        runDatabaseTask(() -> {
            if (isStillAuthorized(conn, req.roomId(), session))
                error(conn, req, code, message, true);
        }).whenComplete((ignored, failure) -> {
            if (failure != null && unwrap(failure) instanceof SQLException) sendDatabaseError(conn, req, unwrap(failure));
        });
    }

    private void handlePrivateFailure(ClientConnection conn, Envelope req, Session session, Throwable failure) {
        Throwable cause = unwrap(failure);
        if (cause instanceof SQLException) sendPrivateAiError(conn, req, session, ErrorCodes.DB_UNAVAILABLE,
                "Cơ sở dữ liệu hiện không khả dụng.");
        else if (cause instanceof java.util.concurrent.RejectedExecutionException)
            error(conn, req, ErrorCodes.SERVER_BUSY, "Server đang quá tải, hãy thử lại.", true);
        else sendPrivateAiError(conn, req, session, AiClient.errorCode(cause), "Không thể xử lý yêu cầu AI.");
    }

    private static Throwable unwrap(Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof java.util.concurrent.CompletionException
                || cause instanceof java.util.concurrent.ExecutionException) && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private boolean authorizedRoom(ClientConnection conn, Envelope req, Session session) throws SQLException {
        Long roomId = req.roomId();
        if (roomId == null) { error(conn, req, ErrorCodes.INVALID_REQUEST, "Thiếu roomId.", false); return false; }
        if (!rooms.isMember(roomId, session.userId()) || !broadcast.isSubscribed(roomId, conn)) {
            error(conn, req, ErrorCodes.NOT_ROOM_MEMBER, "Bạn cần tham gia phòng trước.", false); return false;
        }
        return true;
    }

    private static void error(ClientConnection conn, Envelope req, String code, String message, boolean retryable) {
        conn.send(Envelope.error(req.requestId(), req.roomId(), code, message, retryable));
    }
}
