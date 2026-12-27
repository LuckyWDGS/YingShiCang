package com.fongmi.android.tv.bean;

import com.fongmi.android.tv.db.AppDatabase;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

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

    /** The 短剧 a history is of: itself, or the only one of the name; empty when there are two, null when there is none. */
    public static String dramaOf(String key, List<String> rows, Predicate<String> drama) {
        if (drama.test(site(key))) return key;
        if (isShared(key, rows, drama)) return "";
        return rows.stream().filter(row -> drama.test(site(row))).findFirst().orElse(null);
    }

    /** Whether what is watched as this 短剧 goes on under that key: anywhere but under another id of its own source. */
    public static boolean goesOn(String watched, String key, Predicate<String> drama) {
        if (watched == null || watched.equals(key) || !drama.test(site(key))) return true;
        return !watched.isEmpty() && !site(watched).equals(site(key));
    }
}
