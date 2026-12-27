package com.fongmi.android.tv.diagnostics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What an upload says about the configuration in use, without naming it: a mark of its sources and how many there are of
 * which kind. The mark is made of the source keys and their api alone and has no secret in it, so the same configuration
 * has the same one on every device, and scripts/fetch_logs.py makes it from a file the reader has (match). Read from the
 * configuration as it came, before anything the user or the app changes in it.
 */
public record ConfigFacts(String cfg, String sites, String plugin) {

    private static final int DIGITS = 16;

    public static ConfigFacts of(JsonObject object) {
        JsonElement listed = object.get("sites");
        JsonArray sites = listed != null && listed.isJsonArray() ? listed.getAsJsonArray() : new JsonArray();
        String spider = text(object, "spider");
        Set<String> keys = new HashSet<>(), packages = new HashSet<>();
        List<String> marks = new ArrayList<>();
        Map<Integer, Integer> types = new TreeMap<>();
        int searchable = 0, js = 0, py = 0, csp = 0;
        for (JsonElement element : sites) {
            if (!element.isJsonObject()) continue;
            JsonObject site = element.getAsJsonObject();
            String key = text(site, "key"), api = text(site, "api");
            // The first of two with one key is the one the app keeps.
            if (key.isEmpty() || !keys.add(key)) continue;
            marks.add(key + "\t" + name(api));
            types.merge(number(site, "type", 0), 1, Integer::sum);
            if (number(site, "searchable", 1) == 1) searchable++;
            if (api.contains(".py")) py++;
            else if (api.contains(".js")) js++;
            else if (api.startsWith("csp_")) {
                csp++;
                String jar = text(site, "jar");
                packages.add(jar.isEmpty() ? spider : jar);
            }
        }
        Collections.sort(marks);
        StringBuilder counts = new StringBuilder().append(marks.size());
        for (Map.Entry<Integer, Integer> type : types.entrySet()) counts.append(" t").append(type.getKey()).append('=').append(type.getValue());
        counts.append(" searchable=").append(searchable).append(" js=").append(js).append(" py=").append(py).append(" jar=").append(csp).append(" packages=").append(packages.size());
        return new ConfigFacts(sha256(String.join("\n", marks)).substring(0, DIGITS), counts.toString(), "");
    }

    /** @param sha the SHA-256 of the plugin package the process uses, null when that is not known; named as in the log and the crash trail */
    public ConfigFacts plugin(String sha) {
        return new ConfigFacts(cfg, sites, sha == null || !sha.matches("[0-9a-f]{64}") ? "" : sha.substring(0, CrashTrail.FINGERPRINT));
    }

    /**
     * The end of an api's address: "./js/x.js?v=2" in the configuration is an address with the configuration's host by
     * the time it is parsed (Decoder), and both have to give one mark.
     */
    static String name(String api) {
        String path = api.trim().replaceFirst("[?#].*$", "").replaceFirst("/+$", "");
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static String text(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    /** One digit at most is a type or a switch the app knows; anything else counts as 9, so the line stays short. */
    private static int number(JsonObject object, String name, int fallback) {
        String value = text(object, name);
        if (value.isEmpty()) return fallback;
        return value.matches("\\d") ? value.charAt(0) - '0' : 9;
    }

    private static String sha256(String text) {
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
