package com.smartchat.core;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/** Bounded asynchronous FIFO per room. A room advances only after its full pipeline completes. */
public final class RoomSerialQueue {
    private final Executor dispatcher;
    private final int capacity;
    private final Map<Long, Lane> lanes = new HashMap<>();
    private int pending;
    private boolean closed;

    public RoomSerialQueue(Executor dispatcher, int capacity) {
        this.dispatcher = dispatcher;
        this.capacity = Math.max(1, capacity);
    }

    public synchronized boolean submit(long roomId, Supplier<? extends CompletionStage<?>> task) {
        if (closed || pending >= capacity) return false;
        Lane lane = lanes.computeIfAbsent(roomId, ignored -> new Lane());
        lane.tasks.addLast(task);
        pending++;
        if (!lane.running) {
            lane.running = true;
            dispatch(roomId, lane);
        }
        return true;
    }

    public synchronized int pendingCount() { return pending; }

    private void dispatch(long roomId, Lane lane) {
        try {
            dispatcher.execute(() -> {
                Supplier<? extends CompletionStage<?>> next;
                synchronized (RoomSerialQueue.this) { next = lane.tasks.peekFirst(); }
                if (next == null) { finish(roomId, lane); return; }
                CompletionStage<?> stage;
                try { stage = next.get(); }
                catch (Throwable error) { stage = java.util.concurrent.CompletableFuture.failedFuture(error); }
                if (stage == null) stage = java.util.concurrent.CompletableFuture.completedFuture(null);
                stage.whenComplete((value, error) -> finish(roomId, lane));
            });
        } catch (RejectedExecutionException e) {
            int dropped = lane.tasks.size();
            lane.tasks.clear();
            pending -= dropped;
            lanes.remove(roomId);
            lane.running = false;
        }
    }

    private synchronized void finish(long roomId, Lane lane) {
        if (lane.tasks.pollFirst() != null) pending--;
        if (lane.tasks.isEmpty() || closed) {
            pending -= lane.tasks.size();
            lane.tasks.clear();
            lanes.remove(roomId, lane);
            lane.running = false;
        } else {
            dispatch(roomId, lane);
        }
    }

    public synchronized void close() {
        closed = true;
        for (Lane lane : lanes.values()) {
            pending -= lane.tasks.size();
            lane.tasks.clear();
        }
        lanes.clear();
        pending = 0;
    }

    private static final class Lane {
        private final ArrayDeque<Supplier<? extends CompletionStage<?>>> tasks = new ArrayDeque<>();
        private boolean running;
    }
}
