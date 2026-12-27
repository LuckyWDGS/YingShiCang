package com.fongmi.android.tv.resource;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.utils.Crypto;
import com.github.catvod.utils.Prefers;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Sources that keep failing sit out for a while, so a search or a filter does not wait on them every
 * time. The caller reports a failed round only when another source answered in it: with the network
 * down everything fails and nothing here should change. A source that fails again after its rest goes
 * straight back; one that answers is forgotten.
 */
public final class SourceBench {

    static final int FAILED_ROUNDS = 3;
    static final long REST_MS = TimeUnit.MINUTES.toMillis(30);

    private static volatile SourceBench search, discovery;

    private final Map<String, Entry> entries = new HashMap<>();
    private final LongSupplier clock;
    private final Consumer<String> saver;
    private final Consumer<String> report;
    private final Executor writer;
    // One write after another, so that the later state is the one kept.
    private final Object writing = new Object();
    private final List<String> rested = new ArrayList<>();
    private boolean queued;
    // Sources that were cut off or refused when last asked. In memory only: a line that is bad today says nothing about tomorrow.
    private final Set<String> lost = new HashSet<>();

    private static final class Entry {
        int rounds;
        long until;
    }

    public SourceBench() {
        this(System::currentTimeMillis, "", value -> {}, message -> {});
    }

    SourceBench(LongSupplier clock, String saved, Consumer<String> saver, Consumer<String> report) {
        this(clock, saved, saver, report, Runnable::run);
    }

    SourceBench(LongSupplier clock, String saved, Consumer<String> saver, Consumer<String> report, Executor writer) {
        this.clock = clock;
        this.saver = saver;
        this.report = report;
        this.writer = writer;
        load(saved);
    }

    public static synchronized SourceBench search() {
        if (search == null) search = lane("search");
        return search;
    }

    public static synchronized SourceBench discovery() {
        if (discovery == null) discovery = lane("discovery");
        return discovery;
    }

    private static synchronized SourceBench lane(String name) {
        String key = "source_bench_" + name;
        return new SourceBench(System::currentTimeMillis, Prefers.getString(key), value -> Prefers.put(key, value),
                message -> DiagnosticLog.write(App.get(), "source_bench", "lane=" + name + " " + message), Task::execute);
    }

    /** The items not resting, or all of them when every one is: better a slow answer than none. */
    public synchronized <T> List<T> active(List<T> items, Function<T, String> id) {
        List<T> active = new ArrayList<>();
        for (T item : items) if (!resting(id.apply(item))) active.add(item);
        if (active.isEmpty()) return items;
        if (active.size() < items.size()) report.accept("skipped=" + (items.size() - active.size()) + " of=" + items.size());
        return active;
    }

    public synchronized boolean resting(String id) {
        return remaining(id) > 0;
    }

    public synchronized long remaining(String id) {
        Entry entry = entries.get(id);
        if (entry == null || entry.until == 0) return 0;
        long left = entry.until - clock.getAsLong();
        // Further ahead than a rest can be: the clock moved back, as on TVs without a battery-backed clock.
        return left > 0 && left <= REST_MS ? left : 0;
    }

    public void failed(String id) {
        failed(java.util.Collections.singletonList(id));
    }

    /** All that failed in one round, written once: with a write for each, Back during a search waited for hundreds of them. */
    public synchronized void failed(Collection<String> ids) {
        boolean changed = false;
        for (String id : ids) {
            if (id == null || id.isEmpty() || resting(id)) continue;
            Entry entry = entries.computeIfAbsent(id, key -> new Entry());
            entry.rounds = Math.min(entry.rounds + 1, FAILED_ROUNDS);
            if (entry.rounds >= FAILED_ROUNDS) {
                entry.until = clock.getAsLong() + REST_MS;
                rested.add(id);
            }
            changed = true;
        }
        if (changed) save();
    }

    public synchronized void answered(String id) {
        lost.remove(id);
        if (entries.remove(id) != null) save();
    }

    /** ids: cut off or refused in a round in which another source answered; failed: all that failed in it, some in another way. */
    public synchronized void lost(Collection<String> ids, Collection<String> failed) {
        lost.removeAll(failed);
        lost.addAll(ids);
    }

    /** It was so when it was last asked, too: that is the source, not a line that broke just now. */
    public synchronized boolean wasLost(String id) {
        return lost.contains(id);
    }

    private void load(String saved) {
        if (saved == null || saved.isEmpty()) return;
        try {
            JsonObject object = JsonParser.parseString(saved).getAsJsonObject();
            for (String id : object.keySet()) {
                long[] value = new Gson().fromJson(object.get(id), long[].class);
                Entry entry = new Entry();
                entry.rounds = (int) value[0];
                entry.until = value[1];
                entries.put(id, entry);
            }
        } catch (RuntimeException ignored) {
            entries.clear();
        }
    }

    private void save() {
        if (queued) return;
        queued = true;
        writer.execute(this::write);
    }

    private void write() {
        synchronized (writing) {
            Map<String, long[]> kept = new HashMap<>();
            List<String> resting;
            synchronized (this) {
                queued = false;
                entries.forEach((id, entry) -> kept.put(id, new long[]{entry.rounds, entry.until}));
                resting = new ArrayList<>(rested);
                rested.clear();
            }
            saver.accept(new Gson().toJson(kept));
            resting.forEach(id -> report.accept("rest=" + Crypto.md5(id)));
        }
    }
}
