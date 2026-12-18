package com.fongmi.android.tv.api.loader;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A plugin package whose download just failed is not asked again for a minute: the sources of that package
 * answer with the same failure at once. Each source used to download the package again in turn (twice each),
 * so a Hisense TV whose secondary package could not be reached logged 487 failed source loads in an hour,
 * about 970 requests to the same address (3.7.4, 2026-12-16). A load of the configuration starts afresh.
 */
final class JarFailures {

    static final long RETRY_MS = 60_000;

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    private record Entry(long at, RuntimeException failure, AtomicInteger answered) {
    }

    /** The failure to answer with instead of asking the package's address, or null when it may be asked. */
    RuntimeException recent(String key, long now) {
        Entry entry = entries.get(key);
        if (entry == null || now - entry.at() < 0 || now - entry.at() >= RETRY_MS) return null;
        entry.answered().incrementAndGet();
        return entry.failure();
    }

    /** A failed download; returns how many calls the previous failure of this package answered. */
    int failed(String key, long now, RuntimeException failure) {
        Entry previous = entries.put(key, new Entry(now, failure, new AtomicInteger()));
        return previous == null ? 0 : previous.answered().get();
    }

    /** The package loaded; returns how many calls its last failure answered. */
    int loaded(String key) {
        Entry previous = entries.remove(key);
        return previous == null ? 0 : previous.answered().get();
    }

    void clear() {
        entries.clear();
    }
}
