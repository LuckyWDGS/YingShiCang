package com.fongmi.android.tv.api.loader;

import java.util.HashMap;
import java.util.Map;

/**
 * Packed plugin packages this process has loaded (their stub's DexNative makes each source class in a
 * native library, which the process cannot unload), kept across configuration loads.
 *
 * The 3.7.5 logs and the 30 days of older ones before them: every chain of plugin aborts ("JNI obj == null"
 * in DexNative.getSpider, 15 of 15) began after the configuration had been loaded at least twice in the
 * same process with the package fetched again, each load making a new class loader for it; the
 * launches after the first abort then lost one source class each. A package already loaded is
 * therefore used again: same content, its loader as it is; changed content at the same place, the
 * loader this process has (the new file is used from the next start, as after plugin_refresh).
 * This is not the whole of it: read again on 2026-12-26, the logs of three devices (3.7.0 to 3.7.8)
 * have the first abort after the first load of the process.
 */
final class PackedLoaders<L> {

    private final Map<String, L> byHash = new HashMap<>();
    private final Map<String, String> hashByPath = new HashMap<>();

    static final class Reuse<L> {
        final L loader;
        final String hash;
        /** true: the same content; false: the file changed and this process keeps the package it loaded. */
        final boolean same;

        Reuse(L loader, String hash, boolean same) {
            this.loader = loader;
            this.hash = hash;
            this.same = same;
        }
    }

    synchronized boolean isEmpty() {
        return byHash.isEmpty();
    }

    /** The loader to use again for this file and content, or null for a new one. */
    synchronized Reuse<L> find(String path, String hash) {
        L same = hash == null ? null : byHash.get(hash);
        if (same != null) return new Reuse<>(same, hash, true);
        String loaded = hashByPath.get(path);
        L earlier = loaded == null ? null : byHash.get(loaded);
        return earlier == null ? null : new Reuse<>(earlier, loaded, false);
    }

    synchronized void add(String path, String hash, L loader) {
        if (hash == null || hash.isEmpty()) return;
        byHash.putIfAbsent(hash, loader);
        hashByPath.putIfAbsent(path, hash);
    }
}
