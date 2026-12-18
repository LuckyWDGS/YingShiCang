package com.fongmi.android.tv.source;

import com.fongmi.android.tv.api.Decoder;
import com.fongmi.android.tv.api.config.ConfigFailure;
import com.fongmi.android.tv.utils.UrlUtil;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;


/** Reads a catalog or one of its stores: the configuration request (platform-checked HTTPS, its decoding), 10s. */
public final class CatalogFetch {

    public static final String TAG = "Catalog";
    public static final long TIMEOUT_MS = 10_000;

    private CatalogFetch() {
    }

    /** @throws IllegalArgumentException the address refused (its own message, or an HTTP refusal) */
    public static Catalog.Listing read(String url, String tag) throws Exception {
        return read(url, tag, CatalogStore.VOD);
    }

    /** @param type CatalogStore.VOD or LIVE: what makes the answer a configuration of its own (sites, lives) */
    public static Catalog.Listing read(String url, String tag, int type) throws Exception {
        String json = Decoder.getJson(UrlUtil.convert(url), tag, TIMEOUT_MS);
        JsonElement element;
        try {
            element = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            throw ConfigFailure.notConfig("不是有效的配置", e);
        }
        if (!element.isJsonObject()) throw ConfigFailure.notConfig("不是有效的配置", null);
        JsonObject object = element.getAsJsonObject();
        if (object.has("msg")) throw ConfigFailure.refused(object.get("msg").isJsonPrimitive() ? object.get("msg").getAsString() : "地址拒绝了请求");
        return Catalog.read(url, object, type == CatalogStore.LIVE ? "lives" : "sites");
    }

    /**
     * Reads one store into the book; the failure, if any, is kept for the screen. Off the main thread.
     * @return the failure's kind for the log (ConfigFailure), or null when the store was read
     */
    public static String readStore(String subscription, String store, String tag) {
        return readStore(CatalogStore.VOD, subscription, store, tag);
    }

    public static String readStore(int type, String subscription, String store, String tag) {
        Catalog.Listing listing = null;
        String error = null;
        String kind = null;
        try {
            listing = read(store, tag, type);
        } catch (Exception e) {
            if (Thread.currentThread().isInterrupted()) return null;
            error = message(e);
            kind = ConfigFailure.kind(e);
        }
        Catalog.Listing result = listing;
        String failure = error;
        CatalogStore.edit(type, book -> {
            book.read(subscription, store, result, failure);
            return null;
        });
        return kind;
    }

    public static String message(Throwable e) {
        String text = e.getMessage();
        if (text == null || text.isEmpty()) return "连接失败";
        // Never an address in what the screen shows.
        text = text.replaceAll("https?://\\S+", "").trim();
        return text.length() > 80 ? text.substring(0, 80) : text;
    }
}
