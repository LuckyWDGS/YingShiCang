package com.fongmi.android.tv.api;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Starts the plugins a search needs on threads of their own. A start under way goes on when the search is left or its
 * source runs out of time, and is there for the next one. It used to be interrupted with the search and thrown away,
 * finished or not, so that the next search began it again and the source was missing from that one too (1378 starts on
 * 62 devices in the logs up to 3.8.1). One still waiting for its turn is called off with its search, so nothing new is
 * started under a detail or the player, and one that never ends is interrupted after a limit of its own.
 */
final class PluginStarts {

    private final ExecutorService workers;
    private final ScheduledExecutorService timer;
    private final long limitMs;

    PluginStarts(ExecutorService workers, ScheduledExecutorService timer, long limitMs) {
        this.workers = workers;
        this.timer = timer;
        this.limitMs = limitMs;
    }

    /** Has a turn at starting a plugin, or throws when the search no longer wants it. */
    interface Turn {
        <T> T take(Callable<T> start) throws Exception;
    }

    <T> T start(Turn turn, long waitMs, Callable<T> start) throws Exception {
        Future<T> running = workers.submit(() -> turn.take(() -> limited(start)));
        try {
            return running.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Exception cause) throw cause;
            if (failed.getCause() instanceof Error cause) throw cause;
            throw failed;
        } catch (InterruptedException | TimeoutException left) {
            running.cancel(false);
            if (left instanceof InterruptedException) Thread.currentThread().interrupt();
            java.io.InterruptedIOException cancelled = new java.io.InterruptedIOException(
                    left instanceof TimeoutException ? "Search deadline exceeded" : "Search cancelled");
            cancelled.initCause(left);
            throw cancelled;
        }
    }

    private <T> T limited(Callable<T> start) throws Exception {
        Thread thread = Thread.currentThread();
        ScheduledFuture<?> limit = timer.schedule(thread::interrupt, limitMs, TimeUnit.MILLISECONDS);
        try {
            return start.call();
        } finally {
            limit.cancel(false);
        }
    }
}
