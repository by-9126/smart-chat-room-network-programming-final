package com.smartchat.ai;

import java.util.List;
import java.util.concurrent.CompletionStage;

/** Asynchronous room-scoped LLM operations. */
public interface AssistantClient {
    record ChatMessage(String sender, String content) { }

    CompletionStage<String> bot(String question);
    CompletionStage<String> summary(List<ChatMessage> messages);
    CompletionStage<String> translate(String text, String targetLanguage);
}
