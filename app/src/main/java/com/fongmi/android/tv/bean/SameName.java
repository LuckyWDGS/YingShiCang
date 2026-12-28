package com.fongmi.android.tv.bean;

import com.fongmi.android.tv.db.AppDatabase;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Histories of one name, by their keys. In 短剧漫剧 a name stands for as many titles as it has ids (user 2026-12-27: of the
 * two 极品皇太子, with 81 and with 93 episodes, the second opened where the first was left and took its card away). Other
 * sources list the versions of one film under one name, and share their place as before. drama: whether a source is 短剧漫剧.
 */
public final class SameName {

    private SameName() {
    }

    private static String site(String key) {
        return key.split(AppDatabase.SYMBOL)[0];
    }

    /** Two titles of one 短剧漫剧 source have the name: of which of them another source's history is cannot be told. */
    public static boolean isShared(String key, List<String> rows, Predicate<String> drama) {
        Map<String, String> ids = new HashMap<>();
        if (drama.test(site(key))) ids.put(site(key), key);
        for (String row : rows) {
            String held = drama.test(site(row)) ? ids.putIfAbsent(site(row), row) : null;
            if (held != null && !held.equals(row)) return true;
        }
        return false;
    }

    /**
     * The 短剧 a history is of: itself, and those of its name, one for each such source. Where two have the name, what
     * another such source has of it can be of either: a key without an id stands for that source, and an empty one for all
     * of them when the history itself is another source's.
     */
    public static List<String> dramasOf(String key, List<String> rows, Predicate<String> drama) {
        boolean itself = drama.test(site(key)), shared = isShared(key, rows, drama);
        if (shared && !itself) return List.of("");
        Set<String> ids = new LinkedHashSet<>();
        if (itself) ids.add(key);
        for (String row : rows) if (drama.test(site(row)) && !site(row).equals(site(key))) ids.add(shared ? site(row) + AppDatabase.SYMBOL : row);
        return List.copyOf(ids);
    }

    /** Whether what is watched as these 短剧 goes on under that key: anywhere but under another id of one of their sources. */
    public static boolean goesOn(List<String> watched, String key, Predicate<String> drama) {
        if (watched.contains(key) || !drama.test(site(key))) return true;
        return watched.stream().noneMatch(item -> item.isEmpty() || site(item).equals(site(key)));
    }

    /** What is watched, now also as the 短剧 of that key. */
    public static List<String> with(List<String> watched, String key) {
        return watched.contains(key) ? watched : Stream.concat(watched.stream(), Stream.of(key)).toList();
    }
}
