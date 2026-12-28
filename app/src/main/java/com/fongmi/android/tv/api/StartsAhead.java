package com.fongmi.android.tv.api;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * The plugins the search page starts ahead, in a queue that moves only while that page or its results are on the screen.
 * All of them used to be handed to the threads at once, and every searchable source of the configuration went on being
 * started under a detail and under the film (user 2026-12-28). A start under way when both pages are left goes on; one
 * that still waits for its turn goes back to the front of the queue, and the queue goes on when either page returns.
 *
 * <p>What a search needs is asked for with {@link #start} and is never held, not even when it has joined one of these.
 */
final class StartsAhead {

    /** id: what tells it from the others (PluginStarts). done: it runs already, or is known not to. */
    record Plugin(Object id, BooleanSupplier done, Callable<?> start) {}

    private final PluginStarts starts;
    private final Executor threads;
    private final int lanes;
    private final LongSupplier configuration;
    private final Consumer<String> log;
    private final ArrayDeque<Plugin> queue = new ArrayDeque<>();
    // The plugins searches wait for, and how many wait for each.
    private final Map<Object, Integer> asked = new HashMap<>();
    // Passed over because a search was having them started; back in the queue when it is called off before they had their turn.
    private final Map<Object, Plugin> passed = new HashMap<>();
    private long madeFor = Long.MIN_VALUE;
    private int pages, busy, unbegun;
    private boolean paused;

    /** configuration: the revision of the one in use; the queue of another is dropped. */
    StartsAhead(PluginStarts starts, Executor threads, int lanes, LongSupplier configuration, Consumer<String> log) {
        this.starts = starts;
        this.threads = threads;
        this.lanes = lanes;
        this.configuration = configuration;
        this.log = log;
    }

    synchronized void add(long revision, List<Plugin> plugins) {
        renew(revision);
        queue.addAll(plugins);
        work();
    }

    synchronized void addFirst(long revision, Plugin plugin) {
        renew(revision);
        if (queue.stream().noneMatch(waiting -> waiting.id.equals(plugin.id))) queue.addFirst(plugin);
        work();
    }

    private void renew(long revision) {
        if (madeFor == revision) return;
        madeFor = revision;
        queue.clear();
        passed.clear();
        paused = false;
    }

    /** One of the two pages came on the screen. It does so before the other has left it, so there is no gap between them. */
    void shown() {
        int left;
        synchronized (this) {
            if (pages++ > 0) return;
            left = paused ? left() : 0;
            paused = false;
            work();
        }
        if (left > 0) log.accept("outcome=resumed left=" + left);
    }

    void hidden() {
        int left;
        synchronized (this) {
            if (pages == 0 || --pages > 0) return;
            left = left();
            paused = left > 0;
        }
        if (left > 0) log.accept("outcome=paused left=" + left);
    }

    synchronized boolean isShown() {
        return pages > 0;
    }

    private int left() {
        return madeFor == configuration.getAsLong() ? queue.size() + unbegun : 0;
    }

    /** For a search. waitMs: how long it has, asked for each try. */
    <T> T start(Object plugin, Callable<Long> waitMs, Callable<T> start) throws Exception {
        synchronized (this) { asked.merge(plugin, 1, Integer::sum); }
        try {
            T started;
            // null: it joined a start ahead in the very moment that one was put off.
            do started = starts.start(plugin, waitMs.call(), start); while (started == null);
            return started;
        } finally {
            synchronized (this) {
                if (asked.computeIfPresent(plugin, (id, count) -> count > 1 ? count - 1 : null) == null) again(passed.remove(plugin));
            }
        }
    }

    /** One that runs by now is skipped when its turn comes. */
    private void again(Plugin plugin) {
        if (plugin == null || madeFor != configuration.getAsLong()) return;
        queue.addLast(plugin);
        work();
    }

    private void work() {
        if (pages == 0) return;
        for (int more = Math.min(lanes - busy, queue.size()); more > 0; more--) {
            busy++;
            threads.execute(this::lane);
        }
    }

    private void lane() {
        for (Turn turn = take(); turn != null; turn = take()) {
            try {
                if (!turn.plugin.done.getAsBoolean()) turn.leftToSearch = !starts.ahead(turn.plugin.id, turn);
            } catch (Throwable ignored) {
                // The search reports its own failure.
            }
            over(turn);
        }
    }

    private synchronized Turn take() {
        if (madeFor != configuration.getAsLong()) { queue.clear(); passed.clear(); }
        Plugin next = pages == 0 ? null : queue.poll();
        if (next == null) {
            busy--;
            return null;
        }
        unbegun++;
        return new Turn(next, madeFor);
    }

    private synchronized boolean begin(Turn turn) {
        boolean goesOn = pages > 0 && turn.madeFor == configuration.getAsLong() || asked.containsKey(turn.plugin.id);
        if (goesOn) unbegun--;
        turn.begun = goesOn;
        turn.putOff = !goesOn;
        return goesOn;
    }

    private synchronized void over(Turn turn) {
        if (!turn.begun) unbegun--;
        if (turn.madeFor != madeFor) return;
        if (turn.putOff) queue.addFirst(turn.plugin);
        else if (turn.leftToSearch) {
            if (asked.containsKey(turn.plugin.id)) passed.put(turn.plugin.id, turn.plugin);
            // Called off in this very moment.
            else queue.addLast(turn.plugin);
        }
    }

    /** One start ahead, called when PluginStarts has a turn for it: whether it still may is asked only then. */
    private final class Turn implements Callable<Object> {
        final Plugin plugin;
        final long madeFor;
        boolean begun, putOff, leftToSearch;

        Turn(Plugin plugin, long madeFor) {
            this.plugin = plugin;
            this.madeFor = madeFor;
        }

        @Override public Object call() throws Exception {
            return begin(this) ? plugin.start.call() : null;
        }
    }
}
