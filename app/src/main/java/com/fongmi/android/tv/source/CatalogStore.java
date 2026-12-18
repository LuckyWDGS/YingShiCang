package com.fongmi.android.tv.source;

import com.github.catvod.utils.Prefers;

import org.greenrobot.eventbus.EventBus;

import java.util.function.Function;

/**
 * The catalogs, saved in the app's preferences (so a backup and its restore carry them, as they do every
 * preference), one key for VOD addresses and one for live addresses (live catalogs: 2026-12-17). Every change is
 * written at once and announced with Changed. The methods without a type are VOD's.
 */
public final class CatalogStore {

    /** Config's types. */
    public static final int VOD = 0;
    public static final int LIVE = 1;

    private static final String[] KEYS = {"vod_catalogs", "live_catalogs"};

    /** Posted after every change, on the thread that made it. */
    public record Changed(int type) {
    }

    private static final String[] raw = new String[KEYS.length];
    private static final CatalogBook[] books = new CatalogBook[KEYS.length];

    private CatalogStore() {
    }

    private static int index(int type) {
        if (type < 0 || type >= KEYS.length) throw new IllegalArgumentException("No catalogs for type " + type);
        return type;
    }

    private static CatalogBook book(int type) {
        int i = index(type);
        String now = Prefers.getString(KEYS[i], "");
        // A restored backup writes the preference behind this cache's back.
        if (books[i] == null || !now.equals(raw[i])) {
            raw[i] = now;
            books[i] = CatalogBook.from(now);
        }
        return books[i];
    }

    /** A copy to read from, safe to keep. */
    public static CatalogBook read() {
        return read(VOD);
    }

    public static synchronized CatalogBook read(int type) {
        return book(type).copy();
    }

    public static boolean isEmpty() {
        return isEmpty(VOD);
    }

    public static synchronized boolean isEmpty(int type) {
        return book(type).isEmpty();
    }

    public static boolean contains(String url) {
        return contains(VOD, url);
    }

    public static synchronized boolean contains(int type, String url) {
        return url != null && book(type).find(url) != null;
    }

    public static <T> T edit(Function<CatalogBook, T> change) {
        return edit(VOD, change);
    }

    public static <T> T edit(int type, Function<CatalogBook, T> change) {
        T result;
        synchronized (CatalogStore.class) {
            CatalogBook current = book(type);
            result = change.apply(current);
            raw[index(type)] = current.toJson();
            Prefers.put(KEYS[index(type)], raw[index(type)]);
        }
        EventBus.getDefault().post(new Changed(type));
        return result;
    }

    /** Taken from a copy: what it names does not move with a later change. */
    public static CatalogBook.Candidate candidate(String subscription) {
        return candidate(VOD, subscription);
    }

    public static synchronized CatalogBook.Candidate candidate(int type, String subscription) {
        return book(type).copy().candidate(subscription);
    }
}
