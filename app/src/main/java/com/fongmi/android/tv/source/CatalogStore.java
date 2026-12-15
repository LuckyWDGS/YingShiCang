package com.fongmi.android.tv.source;

import com.github.catvod.utils.Prefers;

import org.greenrobot.eventbus.EventBus;

import java.util.function.Function;

/**
 * The catalogs, saved in the app's preferences (so a backup and its restore carry them, as they do every
 * preference) under one key. Every change is written at once and announced with Changed.
 */
public final class CatalogStore {

    private static final String KEY = "vod_catalogs";

    /** Posted after every change, on the thread that made it. */
    public record Changed() {
    }

    private static String raw;
    private static CatalogBook book;

    private CatalogStore() {
    }

    private static CatalogBook book() {
        String now = Prefers.getString(KEY, "");
        // A restored backup writes the preference behind this cache's back.
        if (book == null || !now.equals(raw)) {
            raw = now;
            book = CatalogBook.from(now);
        }
        return book;
    }

    /** A copy to read from, safe to keep. */
    public static synchronized CatalogBook read() {
        return book().copy();
    }

    public static synchronized boolean isEmpty() {
        return book().isEmpty();
    }

    public static synchronized boolean contains(String url) {
        return url != null && book().find(url) != null;
    }

    public static <T> T edit(Function<CatalogBook, T> change) {
        T result;
        synchronized (CatalogStore.class) {
            CatalogBook current = book();
            result = change.apply(current);
            raw = current.toJson();
            Prefers.put(KEY, raw);
        }
        EventBus.getDefault().post(new Changed());
        return result;
    }

    /** Taken from a copy: what it names does not move with a later change. */
    public static synchronized CatalogBook.Candidate candidate(String subscription) {
        return book().copy().candidate(subscription);
    }
}
