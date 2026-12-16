package com.fongmi.android.tv.api.config;

import com.fongmi.android.tv.source.Catalog;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.concurrent.CancellationException;

/** Transport recovery only. Source selection and plugin initialization remain with VodConfig. */
public final class VodConfigFetch {
    public static final long ATTEMPT_TIMEOUT_MS = 10_000;
    public static final long CACHE_TTL_MS = 24 * 60 * 60 * 1000L;

    public interface Transport { String fetch() throws Exception; }
    /** failure: why the address gave nothing usable when the saved copy stands in (for the log), else null. */
    public record Loaded(JsonObject object, boolean cached, Throwable failure) {}

    private VodConfigFetch() {}

    public static Loaded load(String url, String cache, long now, Transport transport) throws Exception {
        IOException failure = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            checkCanceled();
            try {
                JsonObject object = parse(transport.fetch());
                checkCanceled();
                return new Loaded(object, false, null);
            } catch (IOException e) {
                checkCanceled();
                if ("Canceled".equals(e.getMessage())) throw e;
                failure = e;
            }
        }
        checkCanceled();
        // No answer from the address: the last configuration it gave is used whatever its age. A TV switched
        // on after four days had nothing at all for 4.5 minutes while its address timed out (2026-11-23);
        // the 24 hours only decide whether a start may skip asking first.
        JsonObject saved = cached(url, cache, now, Long.MAX_VALUE);
        if (saved != null) return new Loaded(saved, true, failure);
        throw failure;
    }

    private static void checkCanceled() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    static JsonObject parse(String json) throws IOException {
        JsonObject object;
        try {
            JsonElement element = JsonParser.parseString(json);
            if (!element.isJsonObject()) throw new IllegalArgumentException();
            object = element.getAsJsonObject();
        } catch (RuntimeException e) {
            throw ConfigFailure.notConfig(ConfigFailure.NOT_CONFIG, e);
        }
        // Explicit provider responses and valid empty configurations must not resurrect stale sites.
        if (object.has("msg")) throw ConfigFailure.refused(object.get("msg").toString());
        // A catalog ("urls" lines, "storeHouse" stores; #57) is an answer when it lists something, or when the
        // address is a configuration as well. A pure "storeHouse" was refused here as having no sites.
        if (Catalog.declares(object)) {
            if (!nonEmpty(object, "urls") && !nonEmpty(object, "storeHouse") && !Catalog.hasSites(object))
                throw ConfigFailure.noLines();
        } else if (!Catalog.hasSites(object)) {
            throw ConfigFailure.noSites();
        }
        return object;
    }

    private static boolean nonEmpty(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonArray() && !object.getAsJsonArray(key).isEmpty();
    }

    /** A catalog alone is not kept as the saved copy: its lines are, each as the configuration it is. */
    static boolean catalogOnly(JsonObject object) {
        return Catalog.declares(object) && !Catalog.hasSites(object);
    }

    public static String snapshot(String url, JsonObject object, long now) {
        if (catalogOnly(object)) return "";
        JsonObject record = new JsonObject();
        record.addProperty("version", 1);
        record.addProperty("url", url);
        record.addProperty("savedAt", now);
        record.add("payload", object.deepCopy());
        return record.toString();
    }

    /**
     * The saved copy to start from before asking the network (Xiaomi TV: a slow configuration address held
     * Home for 21s before the saved copy was used): the same address, saved within the cache lifetime.
     */
    public static JsonObject saved(String url, String cache, long now) {
        return cached(url, cache, now, CACHE_TTL_MS);
    }

    public enum Refresh {
        /** The address answered the same configuration. */
        SAME,
        /** The address answered another configuration: it is saved and used from the next start. */
        CHANGED,
        /** No answer (network, timeout, 408/429/5xx): the saved copy stays. */
        UNREACHABLE,
        /** An explicit answer that is not a configuration (msg, no sites, other 4xx): the saved copy goes. */
        REFUSED
    }

    /** failure: why, when UNREACHABLE or REFUSED (for the log). */
    public record Refreshed(Refresh kind, JsonObject fresh, Throwable failure) {}

    /** Checks the address in the background after a start from the saved copy, once. */
    public static Refreshed refresh(JsonObject saved, Transport transport) {
        try {
            JsonObject fresh = parse(transport.fetch());
            return new Refreshed(fresh.equals(saved) ? Refresh.SAME : Refresh.CHANGED, fresh, null);
        } catch (IOException | CancellationException e) {
            return new Refreshed(Refresh.UNREACHABLE, null, e);
        } catch (Exception e) {
            return new Refreshed(Refresh.REFUSED, null, e);
        }
    }

    private static JsonObject cached(String url, String cache, long now, long maxAge) {
        try {
            JsonObject record = JsonParser.parseString(cache).getAsJsonObject();
            long age = now - record.get("savedAt").getAsLong();
            if (record.get("version").getAsInt() != 1 || !url.equals(record.get("url").getAsString())
                    || age < 0 || age >= maxAge) return null;
            JsonObject object = parse(record.get("payload").toString());
            return catalogOnly(object) ? null : object;
        } catch (Exception ignored) {
            return null;
        }
    }
}
