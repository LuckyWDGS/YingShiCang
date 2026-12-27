package com.fongmi.android.tv.api.loader;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Source classes a plugin package turned out not to hold, kept across launches for that exact package
 * (Xiaomi TV: the configuration names csp_XPathGuard, the package has no such class, and every launch
 * tried it again). A new package, or a month, asks again. An aggregate configuration can name hundreds
 * of them (Xiaomi TV 2026-11-23: 410 of about 1200 sources; with room for 16 they were tried and logged
 * again at every launch).
 */
final class MissingClasses {

    static final long KEEP_MS = 30L * 24 * 60 * 60 * 1000;
    static final int MAX = 1024;

    private record Entry(String api, String artifact, long time) {
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final long keepMs;
    private final boolean eachPackage;

    MissingClasses(String saved) {
        this(saved, KEEP_MS);
    }

    /** The same memory with another keeping time (GoneScripts). */
    MissingClasses(String saved, long keepMs) {
        this(saved, keepMs, false);
    }

    /**
     * For JarLoader's classes whose creation ended the process: two packages with a class of one name can both have done
     * that, so here one does not take the other's place. Written as before, a line for each: what 3.8.1 kept, one package
     * for a class, is read as it is.
     */
    static MissingClasses forEachPackage(String saved, long keepMs) {
        return new MissingClasses(saved, keepMs, true);
    }

    private MissingClasses(String saved, long keepMs, boolean eachPackage) {
        this.keepMs = keepMs;
        this.eachPackage = eachPackage;
        if (saved == null) return;
        for (String line : saved.split("\n")) {
            String[] parts = line.split("\t");
            if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty()) continue;
            try {
                entries.put(key(parts[0], parts[1]), new Entry(parts[0], parts[1], Long.parseLong(parts[2])));
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private String key(String api, String artifact) {
        return eachPackage ? api + "\t" + artifact : api;
    }

    /** Whether anything is kept for this class; the package is hashed only then. */
    synchronized boolean tracks(String api) {
        return eachPackage ? entries.values().stream().anyMatch(entry -> entry.api().equals(api)) : entries.containsKey(api);
    }

    synchronized boolean isEmpty() {
        return entries.isEmpty();
    }

    synchronized boolean known(String api, String artifact, long now) {
        Entry entry = entries.get(key(api, artifact));
        if (entry == null || artifact == null || !entry.artifact().equals(artifact)) return false;
        long age = now - entry.time();
        return age >= 0 && age < keepMs;
    }

    /** True when what is kept changed. */
    synchronized boolean remember(String api, String artifact, long now) {
        if (api == null || api.isEmpty() || artifact == null || artifact.isEmpty()) return false;
        if (known(api, artifact, now)) return false;
        entries.remove(key(api, artifact));
        entries.put(key(api, artifact), new Entry(api, artifact, now));
        Iterator<String> oldest = entries.keySet().iterator();
        while (entries.size() > MAX && oldest.hasNext()) {
            oldest.next();
            oldest.remove();
        }
        return true;
    }

    /** The class is there after all (another package now): true when something was dropped. */
    synchronized boolean forget(String api) {
        return entries.values().removeIf(entry -> entry.api().equals(api));
    }

    synchronized String save() {
        StringBuilder builder = new StringBuilder();
        for (Entry entry : entries.values()) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(entry.api()).append('\t').append(entry.artifact()).append('\t').append(entry.time());
        }
        return builder.toString();
    }
}
