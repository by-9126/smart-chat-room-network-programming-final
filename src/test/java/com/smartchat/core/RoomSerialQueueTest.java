package com.smartchat.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

class RoomSerialQueueTest {
    @Test
    void serializesPerRoomAndRejectsWhenBoundedQueueIsFull() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        RoomSerialQueue queue = new RoomSerialQueue(executor, 2);
        CompletableFuture<Void> firstCompletion = new CompletableFuture<>();
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        AtomicInteger order = new AtomicInteger();
        try {
            assertTrue(queue.submit(7, () -> {
                assertEquals(0, order.getAndIncrement()); firstStarted.countDown(); return firstCompletion;
            }));
            assertTrue(queue.submit(7, () -> {
                assertEquals(1, order.getAndIncrement()); secondStarted.countDown();
                return CompletableFuture.completedFuture(null);
            }));
            assertTrue(firstStarted.await(1, TimeUnit.SECONDS));
            assertFalse(queue.submit(7, () -> CompletableFuture.completedFuture(null)));
            assertEquals(2, queue.pendingCount());
            assertEquals(1, secondStarted.getCount());
            firstCompletion.complete(null);
            assertTrue(secondStarted.await(1, TimeUnit.SECONDS));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
            while (queue.pendingCount() != 0 && System.nanoTime() < deadline) Thread.sleep(2);
            assertEquals(0, queue.pendingCount());
        } finally { queue.close(); executor.shutdownNow(); }
    }
}
