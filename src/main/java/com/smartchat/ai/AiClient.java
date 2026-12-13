package com.smartchat.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.smartchat.config.Config;
import com.smartchat.protocol.ErrorCodes;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Semaphore;

/** Bounded nonblocking HTTP client for the internal FastAPI service. */
public final class AiClient implements ModerationClient, AssistantClient {
    private final HttpClient http;
    private final URI moderateUri;
    private final Duration requestTimeout;
    private final Duration llmTimeout;
    private final Semaphore moderationInFlight;
    private final Semaphore llmInFlight;

    public AiClient(Config config) {
        Duration connectTimeout = Duration.ofMillis(Math.max(100, config.getInt("AI_CONNECT_TIMEOUT_MS", 2000)));
        requestTimeout = Duration.ofMillis(Math.max(100, config.getInt("AI_MODERATION_TIMEOUT_MS", 2000)));
        llmTimeout = Duration.ofMillis(Math.max(1000, config.getInt("LLM_TIMEOUT_MS", 25_000)));
        moderationInFlight = new Semaphore(Math.max(1, config.getInt("AI_MAX_IN_FLIGHT", 32)));
        llmInFlight = new Semaphore(Math.max(1, config.getInt("LLM_MAX_IN_FLIGHT", 8)));
        // Pin HTTP/1.1: the local Uvicorn/h11 service can accept the negotiated
        // HTTP/2-preferred request but loses its streamed JSON body on downgrade.
        http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout).build();
        String base = config.get("AI_BASE_URL", "http://127.0.0.1:5000").replaceAll("/+$", "");
        moderateUri = URI.create(base + "/api/moderate");
    }

    @Override
    public CompletableFuture<Result> moderate(String text) {
        JsonObject payload = new JsonObject(); payload.addProperty("text", text);
        return post("moderate", payload, requestTimeout).thenApply(this::decodeModeration);
    }

    @Override
    public CompletableFuture<String> bot(String question) {
        JsonObject payload = new JsonObject(); payload.addProperty("question", question);
        return post("bot", payload, llmTimeout).thenApply(this::decodeText);
    }

    @Override
    public CompletableFuture<String> summary(List<ChatMessage> messages) {
        JsonArray rows = new JsonArray();
        messages.stream().limit(30).forEach(message -> {
            JsonObject row = new JsonObject(); row.addProperty("sender", message.sender());
            row.addProperty("content", message.content()); rows.add(row);
        });
        JsonObject payload = new JsonObject(); payload.add("messages", rows);
        return post("summary", payload, llmTimeout).thenApply(this::decodeText);
    }

    @Override
    public CompletableFuture<String> translate(String text, String targetLanguage) {
        JsonObject payload = new JsonObject(); payload.addProperty("text", text);
        payload.addProperty("target_language", targetLanguage);
        return post("translate", payload, llmTimeout).thenApply(this::decodeText);
    }

    private CompletableFuture<JsonObject> post(String endpoint, JsonObject payload, Duration timeout) {
        Semaphore limiter = endpoint.equals("moderate") ? moderationInFlight : llmInFlight;
        if (!limiter.tryAcquire()) {
            return CompletableFuture.failedFuture(new AiException(ErrorCodes.SERVER_BUSY, "AI request capacity reached"));
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(moderateUri.resolve("./" + endpoint))
                    .timeout(timeout).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
            CompletableFuture<JsonObject> result = http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .thenApply(this::decodeJson);
            result.whenComplete((value, error) -> limiter.release());
            return result;
        } catch (RuntimeException e) {
            limiter.release();
            return CompletableFuture.failedFuture(e);
        }
    }

    private JsonObject decodeJson(HttpResponse<String> response) {
        if (response.statusCode() == 429) {
            throw new CompletionException(new AiException(ErrorCodes.SERVER_BUSY, "AI service is overloaded"));
        }
        if (response.statusCode() == 504) {
            throw new CompletionException(new AiException(ErrorCodes.AI_TIMEOUT, "AI service timed out"));
        }
        if (response.statusCode() != 200) {
            throw new CompletionException(new AiException(ErrorCodes.AI_UNAVAILABLE,
                    "AI service returned HTTP " + response.statusCode()));
        }
        try {
            return JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new CompletionException(new AiException(ErrorCodes.AI_UNAVAILABLE,
                    "AI service returned invalid JSON", e));
        }
    }

    private Result decodeModeration(JsonObject json) {
        try {
            boolean toxic = json.get("is_toxic").getAsBoolean();
            double confidence = json.get("confidence").getAsDouble();
            String version = json.get("model_version").getAsString();
            if (!Double.isFinite(confidence) || confidence < 0 || confidence > 1 || version.isBlank()) {
                throw new IllegalArgumentException("invalid inference fields");
            }
            return new Result(toxic, confidence, version);
        } catch (RuntimeException e) {
            throw new CompletionException(new AiException(ErrorCodes.AI_UNAVAILABLE,
                    "Moderation service returned an invalid response", e));
        }
    }

    private String decodeText(JsonObject json) {
        try {
            String text = json.get("text").getAsString().strip();
            if (text.isEmpty() || text.length() > 8192) throw new IllegalArgumentException("invalid text result");
            return text;
        } catch (RuntimeException e) {
            throw new CompletionException(new AiException(ErrorCodes.AI_UNAVAILABLE,
                    "AI service returned invalid text", e));
        }
    }

    public static String errorCode(Throwable error) {
        Throwable cause = error;
        while ((cause instanceof CompletionException || cause instanceof java.util.concurrent.ExecutionException)
                && cause.getCause() != null) cause = cause.getCause();
        if (cause instanceof AiException ai) return ai.code();
        if (cause instanceof java.net.http.HttpTimeoutException || cause instanceof java.net.ConnectException
                || cause instanceof java.net.UnknownHostException || cause instanceof java.io.IOException
                || cause instanceof java.util.concurrent.TimeoutException) {
            return cause instanceof java.net.http.HttpTimeoutException || cause instanceof java.util.concurrent.TimeoutException
                    ? ErrorCodes.AI_TIMEOUT : ErrorCodes.AI_UNAVAILABLE;
        }
        return ErrorCodes.AI_UNAVAILABLE;
    }

    public static final class AiException extends RuntimeException {
        private final String code;
        public AiException(String code, String message) { super(message); this.code = code; }
        public AiException(String code, String message, Throwable cause) { super(message, cause); this.code = code; }
        public String code() { return code; }
    }
}
