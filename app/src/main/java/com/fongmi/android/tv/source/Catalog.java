package com.fongmi.android.tv.source;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import okhttp3.HttpUrl;

/**
 * What a configuration address answered, read as a catalog (#57, user 2026-12-15): a list of lines ("urls", each a
 * configuration) or a list of stores ("storeHouse", each an address that answers such a list or a configuration).
 * Entries name themselves with name/url or sourceName/sourceUrl, either way round; empty, repeated and unusable
 * entries are left out, in order. Before this only "urls" was read, its first entry alone, and a pure "storeHouse"
 * was refused as having no sites.
 */
public final class Catalog {

    /** Per list: a 58-line catalog was the largest seen; this bounds a wrong answer, not a real one. */
    public static final int MAX_ENTRIES = 300;

    public record Entry(String name, String url) {
    }

    /**
     * @param sites  the answer is also a configuration itself (sites of its own, or lives for a live address)
     * @param lines  configurations listed under "urls"
     * @param stores addresses listed under "storeHouse"
     */
    public record Listing(boolean sites, List<Entry> lines, List<Entry> stores) {
        public boolean isCatalog() {
            return !lines.isEmpty() || !stores.isEmpty();
        }
    }

    private Catalog() {
    }

    /** Whether the answer declares a catalog at all, usable or not. */
    public static boolean declares(JsonObject object) {
        return object.has("urls") || object.has("storeHouse");
    }

    public static boolean hasSites(JsonObject object) {
        return hasList(object, "sites");
    }

    /** A non-empty array of objects under the key: "sites" for a VOD configuration, "lives" for a live one. */
    public static boolean hasList(JsonObject object, String key) {
        JsonElement items = object.get(key);
        if (items == null || !items.isJsonArray() || items.getAsJsonArray().isEmpty()) return false;
        for (JsonElement item : items.getAsJsonArray()) if (!item.isJsonObject()) return false;
        return true;
    }

    /** @param base the address that answered, for relative entries */
    public static Listing read(String base, JsonObject object) {
        return read(base, object, "sites");
    }

    /** @param own the list that makes the answer a configuration of its own: "sites", or "lives" for a live address */
    public static Listing read(String base, JsonObject object, String own) {
        return new Listing(hasList(object, own), entries(base, object.get("urls")), entries(base, object.get("storeHouse")));
    }

    static List<Entry> entries(String base, JsonElement element) {
        if (element == null || !element.isJsonArray()) return Collections.emptyList();
        JsonArray array = element.getAsJsonArray();
        List<Entry> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonElement item : array) {
            if (result.size() >= MAX_ENTRIES) break;
            if (item == null || !item.isJsonObject()) continue;
            JsonObject entry = item.getAsJsonObject();
            String url = address(base, text(entry, "url", "sourceUrl"));
            if (url == null || !seen.add(url)) continue;
            result.add(new Entry(name(text(entry, "name", "sourceName"), url), url));
        }
        return result;
    }

    private static String text(JsonObject object, String first, String second) {
        for (String key : new String[]{first, second}) {
            JsonElement value = object.get(key);
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                String text = value.getAsString().trim();
                if (!text.isEmpty()) return text;
            }
        }
        return "";
    }

    /** An http(s) address, a relative one taken against the base; anything else is no entry. */
    static String address(String base, String value) {
        if (value.isEmpty() || value.length() > 4096 || value.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) return null;
        HttpUrl url = HttpUrl.parse(value);
        if (url == null) {
            HttpUrl parent = base == null ? null : HttpUrl.parse(base);
            if (parent == null || value.contains("://")) return null;
            url = parent.resolve(value);
        }
        if (url == null || !url.username().isEmpty() || !url.password().isEmpty()) return null;
        // As the address was written (OkHttp would re-encode it): signed query strings stay as they are.
        return HttpUrl.parse(value) != null ? value : url.toString();
    }

    /** The entry's own name; without one, the file or host, never the whole address with its query. */
    static String name(String value, String url) {
        if (!value.isEmpty() && value.chars().noneMatch(Character::isISOControl)) return value.length() > 60 ? value.substring(0, 60) : value;
        try {
            return SourceNames.fallback(url);
        } catch (RuntimeException e) {
            HttpUrl parsed = HttpUrl.parse(url);
            return parsed == null ? "线路" : parsed.host();
        }
    }
}
