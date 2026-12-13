package com.smartchat.core;

import com.smartchat.config.Config;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small, explicit fallback checks used only when remote ML is unavailable. */
public final class LocalModerationRules {
    private static final Pattern URL = Pattern.compile("(?i)\\bhttps?://\\S+");
    private final List<String> blockedTerms;

    public LocalModerationRules(Config config) {
        blockedTerms = Arrays.stream(config.get("MODERATION_BLOCKED_TERMS", "").split(","))
                .map(String::strip).filter(s -> !s.isEmpty()).map(s -> s.toLowerCase(Locale.ROOT)).toList();
    }

    public boolean blocks(String text) {
        String normalized = text.toLowerCase(Locale.ROOT);
        if (blockedTerms.stream().anyMatch(normalized::contains)) return true;
        Matcher matcher = URL.matcher(text);
        int urls = 0;
        while (matcher.find() && ++urls < 3) { /* count only to the fallback threshold */ }
        return urls >= 3;
    }
}
