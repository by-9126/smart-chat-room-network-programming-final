package com.smartchat.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.smartchat.ai.AssistantClient;
import com.smartchat.ai.ModerationClient;
import com.smartchat.config.Config;
import com.smartchat.dao.MessageDao;
import com.smartchat.dao.RoomDao;
import com.smartchat.dao.UserDao;
import com.smartchat.protocol.Envelope;
import com.smartchat.protocol.MessageType;
import org.junit.jupiter.api.Test;

import java.net.http.HttpTimeoutException;
import java.sql.SQLException;
import java.time.Instant;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import java.util.Optional;

class ChatModerationTest {
    private static final class MemoryConnection implements ClientConnection {
        private final LinkedBlockingQueue<Envelope> events = new LinkedBlockingQueue<>();
        public String id() { return "alice-connection"; }
        public String remoteAddress() { return "127.0.0.1"; }
        public boolean send(Envelope envelope) { return events.offer(envelope); }
        public void close() { }
        Envelope next() throws InterruptedException {
            Envelope event = events.poll(2, TimeUnit.SECONDS);
            assertNotNull(event, "timed out waiting for async chat response");
            return event;
        }
    }

    private static final class FakeMessages extends MessageDao {
        private final AtomicLong ids = new AtomicLong();
        private final AtomicReference<NewMessage> inserted = new AtomicReference<>();
        private final CopyOnWriteArrayList<NewMessage> allInserted = new CopyOnWriteArrayList<>();
        private volatile List<StoredMessage> historyRows = List.of();
        private volatile StoredMessage visibleMessage;
        private volatile boolean fail;
        FakeMessages() { super(null); }
        @Override public long insert(NewMessage message) throws SQLException {
            if (fail) throw new SQLException("test database unavailable");
            inserted.set(message); allInserted.add(message); return ids.incrementAndGet();
        }
        @Override public HistoryPage history(long roomId, Long beforeId, int limit) {
            return new HistoryPage(historyRows, false, null);
        }
        @Override public Optional<StoredMessage> findVisibleById(long roomId, long messageId) {
            return Optional.ofNullable(visibleMessage).filter(message -> message.roomId() == roomId && message.id() == messageId);
        }
    }

    private record Fixture(ChatService service, MemoryConnection connection, FakeMessages messages) implements AutoCloseable {
        @Override public void close() { service.close(); }
    }

    private Fixture fixture(Config config, ModerationClient moderation) {
        return fixture(config, moderation, null);
    }

    private Fixture fixture(Config config, ModerationClient moderation, AssistantClient assistant) {
        SessionRegistry sessions = new SessionRegistry();
        BroadcastManager broadcast = new BroadcastManager();
        MemoryConnection connection = new MemoryConnection();
        sessions.bind(connection, new Session(9, "alice"));
        broadcast.subscribe(7, connection);
        RoomDao rooms = new RoomDao(null) {
            @Override public boolean isMember(long roomId, long userId) { return roomId == 7 && userId == 9; }
        };
        FakeMessages messages = new FakeMessages();
        ChatService service = new ChatService(sessions, broadcast, new UserDao(null), rooms, messages,
                4, 100, 100, Duration.ofMinutes(5), config, moderation, assistant);
        return new Fixture(service, connection, messages);
    }

    private static Envelope chatRequest(String content) {
        JsonObject payload = new JsonObject(); payload.addProperty("content", content);
        return Envelope.request(MessageType.CHAT, "chat-1", 7L, payload);
    }

    @Test
    void acceptedMessageIsPersistedBeforeAckAndRoomEvent() throws Exception {
        try (Fixture f = fixture(Config.of(java.util.Map.of()),
                text -> CompletableFuture.completedFuture(new ModerationClient.Result(false, 0.13, "v1")))) {
            f.service.handle(f.connection, chatRequest("hello"));
            assertEquals(MessageType.ACK, f.connection.next().type());
            Envelope event = f.connection.next();
            assertEquals(MessageType.MESSAGE, event.type());
            assertEquals("ACCEPTED", event.payloadString("status"));
            assertNotNull(f.messages.inserted.get());
            assertEquals("ML", f.messages.inserted.get().moderationSource());
            assertEquals("ACCEPTED", f.messages.inserted.get().status());
        }
    }

    @Test
    void toxicModelResultIsAuditedAndNeverBroadcast() throws Exception {
        try (Fixture f = fixture(Config.of(java.util.Map.of()),
                text -> CompletableFuture.completedFuture(new ModerationClient.Result(true, 0.91, "v1")))) {
            f.service.handle(f.connection, chatRequest("unsafe"));
            Envelope response = f.connection.next();
            assertEquals(MessageType.ERROR, response.type());
            assertEquals("MESSAGE_BLOCKED", response.payloadString("code"));
            assertEquals("BLOCKED", f.messages.inserted.get().status());
            assertEquals("ML", f.messages.inserted.get().moderationSource());
            assertTrue(f.connection.events.isEmpty());
        }
    }

    @Test
    void aiTimeoutUsesLocalRulesAndMarksCleanFallbackDegraded() throws Exception {
        try (Fixture f = fixture(Config.of(java.util.Map.of("MODERATION_BLOCKED_TERMS", "forbidden")),
                text -> CompletableFuture.failedFuture(new HttpTimeoutException("timed out")))) {
            f.service.handle(f.connection, chatRequest("hello"));
            assertEquals(MessageType.ACK, f.connection.next().type());
            Envelope message = f.connection.next();
            assertEquals(MessageType.MESSAGE, message.type());
            assertEquals("DEGRADED", message.payloadString("status"));
            assertEquals(MessageType.SYSTEM, f.connection.next().type());
            assertEquals("DEGRADED", f.messages.inserted.get().status());
            assertEquals("RULE", f.messages.inserted.get().moderationSource());
        }
    }

    @Test
    void fallbackRuleBlocksAndAuditsWithoutRoomEvent() throws Exception {
        try (Fixture f = fixture(Config.of(java.util.Map.of("MODERATION_BLOCKED_TERMS", "forbidden")),
                text -> CompletableFuture.failedFuture(new HttpTimeoutException("timed out")))) {
            f.service.handle(f.connection, chatRequest("forbidden words"));
            Envelope response = f.connection.next();
            assertEquals(MessageType.ERROR, response.type());
            assertEquals("MESSAGE_BLOCKED", response.payloadString("code"));
            assertEquals("BLOCKED", f.messages.inserted.get().status());
            assertEquals("RULE", f.messages.inserted.get().moderationSource());
            assertTrue(f.connection.events.isEmpty());
        }
    }

    @Test
    void databaseFailureNeverReturnsSuccessfulAckOrBroadcast() throws Exception {
        try (Fixture f = fixture(Config.of(java.util.Map.of()),
                text -> CompletableFuture.completedFuture(new ModerationClient.Result(false, 0.05, "v1")))) {
            f.messages.fail = true;
            f.service.handle(f.connection, chatRequest("hello"));
            Envelope response = f.connection.next();
            assertEquals(MessageType.ERROR, response.type());
            assertEquals("DB_UNAVAILABLE", response.payloadString("code"));
            assertTrue(f.connection.events.isEmpty());
        }
    }

    @Test
    void slowBotDoesNotBlockOrdinaryRoomChatAndBotReplyIsPersisted() throws Exception {
        CompletableFuture<String> delayedBot = new CompletableFuture<>();
        AssistantClient assistant = new AssistantClient() {
            public java.util.concurrent.CompletionStage<String> bot(String question) { return delayedBot; }
            public java.util.concurrent.CompletionStage<String> summary(List<ChatMessage> messages) {
                return CompletableFuture.completedFuture("summary");
            }
            public java.util.concurrent.CompletionStage<String> translate(String text, String language) {
                return CompletableFuture.completedFuture("translation");
            }
        };
        try (Fixture f = fixture(Config.of(java.util.Map.of()),
                text -> CompletableFuture.completedFuture(new ModerationClient.Result(false, 0.02, "v1")), assistant)) {
            f.service.handle(f.connection, chatRequest("@bot answer later"));
            assertEquals(MessageType.ACK, f.connection.next().type());
            assertEquals(MessageType.MESSAGE, f.connection.next().type());

            f.service.handle(f.connection, chatRequest("ordinary chat while bot waits"));
            assertEquals(MessageType.ACK, f.connection.next().type());
            Envelope ordinary = f.connection.next();
            assertEquals(MessageType.MESSAGE, ordinary.type());
            assertEquals("ordinary chat while bot waits", ordinary.payloadString("content"));

            delayedBot.complete("late answer");
            Envelope bot = f.connection.next();
            assertEquals(MessageType.MESSAGE, bot.type());
            assertEquals("BOT", bot.payloadString("messageType"));
            assertEquals("late answer", bot.payloadString("content"));
            assertEquals("BOT", f.messages.inserted.get().messageType());
            assertEquals("ACCEPTED", f.messages.inserted.get().status());
        }
    }

    @Test
    void summaryUsesRoomHistoryAndReturnsOnlyToRequester() throws Exception {
        AtomicReference<List<AssistantClient.ChatMessage>> summarized = new AtomicReference<>();
        AssistantClient assistant = new AssistantClient() {
            public java.util.concurrent.CompletionStage<String> bot(String question) { return CompletableFuture.completedFuture("bot"); }
            public java.util.concurrent.CompletionStage<String> summary(List<ChatMessage> messages) {
                summarized.set(messages); return CompletableFuture.completedFuture("two point summary");
            }
            public java.util.concurrent.CompletionStage<String> translate(String text, String language) {
                return CompletableFuture.completedFuture("translation");
            }
        };
        try (Fixture f = fixture(Config.of(java.util.Map.of()),
                text -> CompletableFuture.completedFuture(new ModerationClient.Result(false, 0.02, "v1")), assistant)) {
            f.messages.historyRows = List.of(
                    new MessageDao.StoredMessage(2, 7, 9L, "alice", "hello", "USER", "ACCEPTED", Instant.now()),
                    new MessageDao.StoredMessage(3, 7, null, "AI Assistant", "reply", "BOT", "ACCEPTED", Instant.now()));
            JsonObject payload = new JsonObject();
            f.service.handle(f.connection, Envelope.request(MessageType.SUMMARY, "sum-1", 7L, payload));
            Envelope result = f.connection.next();
            assertEquals(MessageType.SUMMARY_RESULT, result.type());
            assertEquals("sum-1", result.requestId());
            assertEquals("two point summary", result.payloadString("text"));
            assertEquals(2, summarized.get().size());
        }
    }

    @Test
    void translationIsScopedToVisibleMessageAndDoesNotReplaceStoredText() throws Exception {
        AssistantClient assistant = new AssistantClient() {
            public java.util.concurrent.CompletionStage<String> bot(String question) { return CompletableFuture.completedFuture("bot"); }
            public java.util.concurrent.CompletionStage<String> summary(List<ChatMessage> messages) { return CompletableFuture.completedFuture("summary"); }
            public java.util.concurrent.CompletionStage<String> translate(String text, String language) {
                assertEquals("original Vietnamese text", text); assertEquals("en", language);
                return CompletableFuture.completedFuture("translated text");
            }
        };
        try (Fixture f = fixture(Config.of(java.util.Map.of()),
                text -> CompletableFuture.completedFuture(new ModerationClient.Result(false, 0.02, "v1")), assistant)) {
            f.messages.visibleMessage = new MessageDao.StoredMessage(12, 7, 9L, "alice", "original Vietnamese text",
                    "USER", "ACCEPTED", Instant.now());
            JsonObject payload = new JsonObject(); payload.addProperty("messageId", 12); payload.addProperty("targetLanguage", "en");
            f.service.handle(f.connection, Envelope.request(MessageType.TRANSLATE, "tr-1", 7L, payload));
            Envelope result = f.connection.next();
            assertEquals(MessageType.TRANSLATION, result.type());
            assertEquals("translated text", result.payloadString("text"));
            assertEquals("en", result.payloadString("targetLanguage"));
            assertTrue(f.messages.allInserted.isEmpty());
        }
    }

    @Test
    void nonMembersCannotReadHistorySummarizeOrTranslateAnotherRoom() throws Exception {
        AtomicLong assistantCalls = new AtomicLong();
        AssistantClient assistant = new AssistantClient() {
            public java.util.concurrent.CompletionStage<String> bot(String question) {
                assistantCalls.incrementAndGet(); return CompletableFuture.completedFuture("bot");
            }
            public java.util.concurrent.CompletionStage<String> summary(List<ChatMessage> messages) {
                assistantCalls.incrementAndGet(); return CompletableFuture.completedFuture("summary");
            }
            public java.util.concurrent.CompletionStage<String> translate(String text, String language) {
                assistantCalls.incrementAndGet(); return CompletableFuture.completedFuture("translation");
            }
        };
        try (Fixture f = fixture(Config.of(java.util.Map.of()),
                text -> CompletableFuture.completedFuture(new ModerationClient.Result(false, 0.02, "v1")), assistant)) {
            f.service.handle(f.connection, Envelope.request(MessageType.HISTORY, "private-history", 8L, new JsonObject()));
            f.service.handle(f.connection, Envelope.request(MessageType.SUMMARY, "private-summary", 8L, new JsonObject()));
            JsonObject payload = new JsonObject(); payload.addProperty("messageId", 12); payload.addProperty("targetLanguage", "en");
            f.service.handle(f.connection, Envelope.request(MessageType.TRANSLATE, "private-translation", 8L, payload));

            java.util.Set<String> requestIds = new java.util.HashSet<>();
            for (int i = 0; i < 3; i++) {
                Envelope error = f.connection.next();
                assertEquals(MessageType.ERROR, error.type());
                assertEquals("NOT_ROOM_MEMBER", error.payloadString("code"));
                requestIds.add(error.requestId());
            }
            assertEquals(java.util.Set.of("private-history", "private-summary", "private-translation"), requestIds);
            assertEquals(0, assistantCalls.get(), "unauthorized text must not be sent to the assistant");
        }
    }
}
