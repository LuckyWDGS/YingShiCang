package com.fongmi.android.tv.api;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Starts the plugins a search needs on threads of their own. A start under way goes on when the search is left or its
 * source runs out of time, and is there for the next one. It used to be interrupted with the search and thrown away,
 * finished or not, so that the next search began it again and the source was missing from that one too (1378 starts on
 * 62 devices in the logs up to 3.8.1). One still waiting for its turn is called off with its search, so nothing new is
 * started under a detail or the player, and one that never ends is interrupted after a limit of its own.
 *
 * <p>A start that goes on after its search or its source's time gives its permit back and goes on without one: four slow
 * plugins kept all the turns, and the sources after them, or those of the next search, had their time run out waiting
 * for one (2026-12-26, found in review). As many go on that way as {@code spare} says; one more keeps its permit until
 * one of those has ended. Whoever asks for a plugin that is being started waits for that start.
 */
final class PluginStarts {

    private final ExecutorService workers;
    private final ScheduledExecutorService timer;
    private final Semaphore permits;
    private final int spare;
    private final long limitMs;
    private final Map<Object, Start<?>> starts = new HashMap<>();
    // Left by those who asked, and still with a permit because enough others go on without one.
    private final ArrayDeque<Start<?>> overdue = new ArrayDeque<>();
    private int extra;

    /** workers: enough threads for all who may ask at once, and for the spare starts. */
    PluginStarts(ExecutorService workers, ScheduledExecutorService timer, Semaphore permits, int spare, long limitMs) {
        this.workers = workers;
        this.timer = timer;
        this.permits = permits;
        this.spare = spare;
        this.limitMs = limitMs;
    }

    private static final class Start<T> {
        Future<T> running;
        int askers;
        boolean begun, permit, ahead;
    }

    /**
     * Started before anyone needs it, while the word is still being typed; ends when the start does. It waits for a turn
     * like the others, but a search does not wait for it: started ahead, four slow plugins had all the turns when the
     * search came, and its own sources ran out of time (2026-12-26, found in review).
     *
     * @return false when it is left to a search that has asked for the plugin and waits for its turn.
     */
    <T> boolean ahead(Object plugin, Callable<T> start) throws InterruptedException, ExecutionException {
        Future<?> running;
        synchronized (this) {
            Start<?> under = starts.get(plugin);
            if (under != null && !under.running.isDone()) return under.begun || under.askers == 0;
            running = submit(plugin, start, true).running;
        }
        running.get();
        return true;
    }

    /** plugin: what tells it from the others. */
    <T> T start(Object plugin, long waitMs, Callable<T> start) throws Exception {
        Start<T> asked = ask(plugin, start);
        try {
            return asked.running.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Exception cause) throw cause;
            if (failed.getCause() instanceof Error cause) throw cause;
            throw failed;
        } catch (InterruptedException | TimeoutException left) {
            leave(plugin, asked);
            if (left instanceof InterruptedException) Thread.currentThread().interrupt();
            java.io.InterruptedIOException cancelled = new java.io.InterruptedIOException(
                    left instanceof TimeoutException ? "Search deadline exceeded" : "Search cancelled");
            cancelled.initCause(left);
            throw cancelled;
        }
    }

    @SuppressWarnings("unchecked")
    private synchronized <T> Start<T> ask(Object plugin, Callable<T> start) {
        Start<T> asked = (Start<T>) starts.get(plugin);
        // Over and still here: it was cut short in the queue without having been left (the limit of the start before it on
        // that thread came late). Kept, it would answer for its plugin until the next load of the configuration.
        if (asked == null || asked.running.isDone()) asked = submit(plugin, start, false);
        asked.askers++;
        for (Start<?> other : starts.values()) if (extra < spare && other.permit && other.askers == 0 && !overdue.contains(other)) goOnWithout(other);
        return asked;
    }

    private <T> Start<T> submit(Object plugin, Callable<T> start, boolean ahead) {
        Start<T> fresh = new Start<>();
        fresh.ahead = ahead;
        fresh.running = workers.submit(() -> run(plugin, fresh, start));
        starts.put(plugin, fresh);
        return fresh;
    }

    private synchronized void leave(Object plugin, Start<?> asked) {
        asked.askers--;
        if (!asked.begun) {
            if (asked.askers > 0 || asked.ahead) return;
            starts.remove(plugin, asked);
            // Only its wait for a turn is interrupted: under this lock it cannot begin meanwhile.
            asked.running.cancel(true);
        } else if (asked.permit) {
            if (extra < spare) goOnWithout(asked);
            else if (!overdue.contains(asked)) overdue.add(asked);
        }
    }

    private void goOnWithout(Start<?> start) {
        extra++;
        start.permit = false;
        permits.release();
    }

    private <T> T run(Object plugin, Start<T> asked, Callable<T> start) throws Exception {
        try {
            permits.acquire();
        } catch (InterruptedException cut) {
            forget(plugin, asked);
            throw cut;
        }
        if (!begin(asked)) {
            permits.release();
            throw new CancellationException("Search cancelled");
        }
        try {
            return limited(start);
        } finally {
            ended(plugin, asked);
        }
    }

    private synchronized boolean begin(Start<?> asked) {
        asked.begun = asked.permit = asked.askers > 0 || asked.ahead;
        // One started ahead that was in the queue before a search: it takes no turn from what the search waits for.
        if (asked.begun && asked.askers == 0 && extra < spare && isWaitedFor()) goOnWithout(asked);
        return asked.begun;
    }

    private boolean isWaitedFor() {
        for (Start<?> other : starts.values()) if (other.askers > 0 && !other.begun) return true;
        return false;
    }

    private synchronized void forget(Object plugin, Start<?> asked) {
        starts.remove(plugin, asked);
    }

    private synchronized void ended(Object plugin, Start<?> start) {
        starts.remove(plugin, start);
        if (start.permit) {
            start.permit = false;
            overdue.remove(start);
            permits.release();
            return;
        }
        extra--;
        if (!overdue.isEmpty()) goOnWithout(overdue.poll());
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
