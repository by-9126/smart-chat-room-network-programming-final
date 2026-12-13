package com.smartchat.security;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Giới hạn tốc độ cửa sổ trượt: tối đa {@code max} sự kiện trên mỗi key trong {@code window}. Thread-safe. */
public class RateLimiter {

    private final int max;
    private final long windowNanos;
    private final LongSupplier clock;
    private final Map<String, ArrayDeque<Long>> hits = new ConcurrentHashMap<>();
    private int callsSincePurge = 0;

    public RateLimiter(int max, Duration window) {
        this(max, window, System::nanoTime);
    }

    /** {@code clock} trả nano giây đơn điệu; tiêm vào để test không phải sleep. */
    public RateLimiter(int max, Duration window, LongSupplier clock) {
        this.max = max;
        this.windowNanos = window.toNanos();
        this.clock = clock;
    }

    /** @return true nếu được phép (và ghi nhận một sự kiện); false nếu vượt giới hạn. */
    public boolean tryAcquire(String key) {
        long now = clock.getAsLong();
        purgeOccasionally(now);
        ArrayDeque<Long> q = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && now - q.peekFirst() >= windowNanos) {
                q.pollFirst();
            }
            if (q.size() >= max) {
                return false;
            }
            q.addLast(now);
            return true;
        }
    }

    /** Dọn các key đã hết hạn để map không phình mãi. */
    private void purgeOccasionally(long now) {
        boolean purge;
        synchronized (this) {
            purge = ++callsSincePurge >= 1024;
            if (purge) {
                callsSincePurge = 0;
            }
        }
        if (!purge) {
            return;
        }
        hits.entrySet().removeIf(e -> {
            ArrayDeque<Long> q = e.getValue();
            synchronized (q) {
                return q.isEmpty() || now - q.peekLast() >= windowNanos;
            }
        });
    }
}
