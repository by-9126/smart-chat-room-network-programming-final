package com.smartchat.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import com.smartchat.config.Config;
import com.smartchat.protocol.ErrorCodes;
import com.smartchat.ai.AssistantClient.ChatMessage;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

class AiClientTest {
    @Test
    void sendsJsonAndParsesModerationResponse() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/moderate", exchange -> {
            byte[] request = exchange.getRequestBody().readAllBytes();
            assertTrue(new String(request, StandardCharsets.UTF_8).contains("safe text"));
            byte[] response = "{\"is_toxic\":false,\"confidence\":0.08,\"model_version\":\"unit-v1\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response); exchange.close();
        });
        server.start();
        try {
            AiClient client = client(server, 1000);
            ModerationClient.Result result = client.moderate("safe text").get(2, TimeUnit.SECONDS);
            assertFalse(result.toxic()); assertEquals(0.08, result.confidence()); assertEquals("unit-v1", result.modelVersion());
        } finally { server.stop(0); }
    }

    @Test
    void timeoutIsReportedAsAiTimeout() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/moderate", exchange -> {
            try { Thread.sleep(400); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            byte[] response = "{}".getBytes(StandardCharsets.UTF_8);
            try { exchange.sendResponseHeaders(200, response.length); exchange.getResponseBody().write(response); }
            catch (java.io.IOException ignored) { }
            exchange.close();
        });
        server.start();
        try {
            CompletionException error = assertThrows(CompletionException.class,
                    () -> client(server, 100).moderate("slow").join());
            assertEquals(ErrorCodes.AI_TIMEOUT, AiClient.errorCode(error));
        } finally { server.stop(0); }
    }

    @Test
    void rejectsOutOfRangeConfidence() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/moderate", exchange -> {
            byte[] response = "{\"is_toxic\":true,\"confidence\":4,\"model_version\":\"v1\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length); exchange.getResponseBody().write(response); exchange.close();
        });
        server.start();
        try {
            CompletionException error = assertThrows(CompletionException.class,
                    () -> client(server, 1000).moderate("text").join());
            assertEquals(ErrorCodes.AI_UNAVAILABLE, AiClient.errorCode(error));
        } finally { server.stop(0); }
    }

    @Test
    void callsBotSummaryAndTranslationEndpointsWithScopedPayloads() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        java.util.concurrent.ConcurrentLinkedQueue<String> paths = new java.util.concurrent.ConcurrentLinkedQueue<>();
        server.createContext("/api/bot", exchange -> respondText(exchange, paths, "bot reply"));
        server.createContext("/api/summary", exchange -> respondText(exchange, paths, "short summary"));
        server.createContext("/api/translate", exchange -> respondText(exchange, paths, "translation"));
        server.start();
        try {
            AiClient client = client(server, 1000);
            assertEquals("bot reply", client.bot("question").get(2, TimeUnit.SECONDS));
            assertEquals("short summary", client.summary(List.of(new ChatMessage("alice", "hello")))
                    .get(2, TimeUnit.SECONDS));
            assertEquals("translation", client.translate("xin chào", "en").get(2, TimeUnit.SECONDS));
            assertEquals(java.util.Set.of("/api/bot", "/api/summary", "/api/translate"), java.util.Set.copyOf(paths));
        } finally { server.stop(0); }
    }

    private static void respondText(com.sun.net.httpserver.HttpExchange exchange,
                                    java.util.Queue<String> paths, String text) throws java.io.IOException {
        paths.add(exchange.getRequestURI().getPath());
        exchange.getRequestBody().readAllBytes();
        byte[] response = ("{\"text\":\"" + text + "\"}").getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, response.length); exchange.getResponseBody().write(response); exchange.close();
    }

    private static AiClient client(HttpServer server, int timeoutMs) {
        return new AiClient(Config.of(Map.of("AI_BASE_URL", "http://127.0.0.1:" + server.getAddress().getPort(),
                "AI_CONNECT_TIMEOUT_MS", "500", "AI_MODERATION_TIMEOUT_MS", String.valueOf(timeoutMs),
                "AI_MAX_IN_FLIGHT", "2")));
    }
}
