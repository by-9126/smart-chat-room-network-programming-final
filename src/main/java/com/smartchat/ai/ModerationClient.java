package com.smartchat.ai;

import java.util.concurrent.CompletionStage;

/** Asynchronous boundary to the Python moderation service. */
public interface ModerationClient {
    record Result(boolean toxic, double confidence, String modelVersion) { }

    CompletionStage<Result> moderate(String text);
}
