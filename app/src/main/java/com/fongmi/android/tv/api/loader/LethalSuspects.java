package com.fongmi.android.tv.api.loader;

import com.fongmi.android.tv.diagnostics.CrashTrail;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Source classes that were being made when a native crash ended the process, kept across launches until
 * each is met again in its own plugin package (JarLoader then leaves it out).
 *
 * They used to live in memory only, for the one launch after the crash. A phone on 2026-12-04 (Android
 * 16) crashed making csp_WoGGGuard; the next launch died making another class before it came to that
 * one, the launch after no longer knew of it, and it ended the process a second time. The same happened
 * to csp_Anime1Guard two minutes later.
 *
 * The package's fingerprint says where the class died: the same class name is in many packages, and a user
 * trying configurations one after another would otherwise have it left out of a package where it works. An
 * entry without one ("": an old trail, or a file that could not be read) matches the first package the class
 * is met in.
 */
final class LethalSuspects {

    static final int MAX = 64;

    private final Map<String, Long> entries = new LinkedHashMap<>();
    private final long keepMs;

    LethalSuspects(String saved, long keepMs) {
        this.keepMs = keepMs;
        if (saved == null) return;
        for (String line : saved.split("\n")) {
            String[] parts = line.split("\t", -1);
            if (parts.length != 3 || parts[0].isEmpty()) continue;
            try {
                entries.put(key(parts[0], parts[1]), Long.parseLong(parts[2]));
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private static String key(String api, String pack) {
        return api + "\t" + (pack == null ? "" : pack);
    }

    /** What the last process left. True when what is kept changed. */
    synchronized boolean add(List<CrashTrail.Creating> found, long now) {
        boolean changed = false;
        for (CrashTrail.Creating item : found) {
            if (item.api() == null || item.api().isEmpty() || item.api().indexOf('\t') >= 0) continue;
            String key = key(item.api(), item.pack());
            entries.remove(key);
            entries.put(key, now);
            changed = true;
        }
        Iterator<String> oldest = entries.keySet().iterator();
        while (entries.size() > MAX && oldest.hasNext()) {
            oldest.next();
            oldest.remove();
        }
        return changed;
    }

    /** Drops what is older than the keeping time, or dated ahead of the clock. True when something went. */
    synchronized boolean expire(long now) {
        boolean changed = false;
        for (Iterator<Long> times = entries.values().iterator(); times.hasNext(); ) {
            long age = now - times.next();
            if (age >= 0 && age < keepMs) continue;
            times.remove();
            changed = true;
        }
        return changed;
    }

    /**
     * The class is about to be made in this package: whether it is to be left out, because making it ended a process or
     * because that is known already. A suspect met here goes over to {@code skipped}. That is written down before the
     * suspect is taken off, so a process that ends in between has the one or the other; a package whose content could not
     * be read has nothing to be known by later, and the class stays a suspect.
     *
     * @param older    the name builds up to 3.8.1 gave the package
     * @param artifact the package's whole hash, "" when the file could not be read
     */
    synchronized boolean refuses(String api, String pack, String older, String artifact, MissingClasses skipped, long now, Consumer<String> saveSkipped, Consumer<String> saveSuspects) {
        if (!entries.isEmpty()) expire(now);
        List<String> met = List.of(key(api, pack), key(api, older), key(api, ""));
        if (met.stream().noneMatch(entries::containsKey)) return skipped.known(api, artifact, now);
        if (skipped.remember(api, artifact, now)) saveSkipped.accept(skipped.save());
        if (skipped.known(api, artifact, now)) {
            met.forEach(entries::remove);
            saveSuspects.accept(save());
        }
        return true;
    }

    synchronized boolean isEmpty() {
        return entries.isEmpty();
    }

    synchronized String save() {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, Long> item : entries.entrySet()) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(item.getKey()).append('\t').append(item.getValue());
        }
        return builder.toString();
    }
}
