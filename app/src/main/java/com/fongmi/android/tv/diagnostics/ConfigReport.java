package com.fongmi.android.tv.diagnostics;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.source.CatalogBook;
import com.fongmi.android.tv.source.CatalogStore;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The device facts' "config" (user 2026-12-26), in every upload, the automatic ones too: which VOD configuration is in
 * use and how its load went, so that a report can be tried on the same one. No address, no name, no source key.
 */
final class ConfigReport {

    private ConfigReport() {
    }

    static Map<String, String> collect() {
        try {
            VodConfig config = VodConfig.get();
            return facts(config.getFacts(), fromCatalog(config.getConfig().getUrl()), StartupGuard.paused(), ConfigTrace.get().describe());
        } catch (RuntimeException | LinkageError fault) {
            // These facts only help the reader: a fault in making them must not keep the others, or the log.
            return Map.of("error", fault.getClass().getSimpleName());
        }
    }

    /** cfg, sites and plugin are missing while no configuration is held; load and before are ConfigTrace's. */
    static Map<String, String> facts(ConfigFacts held, boolean catalog, boolean paused, Map<String, String> trace) {
        Map<String, String> facts = new LinkedHashMap<>();
        if (held != null) {
            facts.put("cfg", held.cfg());
            facts.put("sites", held.sites());
            if (!held.plugin().isEmpty()) facts.put("plugin", held.plugin());
        }
        facts.put("catalog", catalog ? "yes" : "no");
        if (paused) facts.put("paused", "yes");
        facts.putAll(trace);
        return facts;
    }

    /** The address in use is the line a catalog last gave, or the catalog's own while none of its lines has loaded. */
    private static boolean fromCatalog(String address) {
        for (CatalogBook.Subscription catalog : CatalogStore.read().subscriptions()) if (address != null && (address.equals(catalog.lastLine) || address.equals(catalog.url))) return true;
        return false;
    }
}
