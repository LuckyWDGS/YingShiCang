package com.fongmi.android.tv.bean;

import com.fongmi.android.tv.db.AppDatabase;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
     * The 短剧 a history is of: itself, and those of its name, one for each such source. For a source that has two of them a
     * key without an id stands: it is one of these, and not known which. So for every source, when the history is of another
     * kind: it can be of either, and what a second source of 短剧漫剧 has of the name can be of the other.
     */
    public static List<String> dramasOf(String key, List<String> rows, Predicate<String> drama) {
        Map<String, String> ids = new LinkedHashMap<>();
        boolean itself = drama.test(site(key)), unknown = !itself && isShared(key, rows, drama);
        if (itself) ids.put(site(key), key);
        for (String row : rows) {
            String either = site(row) + AppDatabase.SYMBOL;
            if (drama.test(site(row)) && !site(row).equals(site(key))) ids.merge(site(row), unknown ? either : row, (held, other) -> held.equals(other) ? held : either);
        }
        return List.copyOf(ids.values());
    }

    /** Whether what is watched as these 短剧 goes on under that key: anywhere but under another id of one of their sources. */
    public static boolean goesOn(List<String> watched, String key, Predicate<String> drama) {
        if (watched.contains(key) || !drama.test(site(key))) return true;
        return watched.stream().noneMatch(item -> site(item).equals(site(key)));
    }

    /** What is watched, now also as the 短剧 of that key. */
    public static List<String> with(List<String> watched, String key) {
        return watched.contains(key) ? watched : Stream.concat(watched.stream(), Stream.of(key)).toList();
    }
}
