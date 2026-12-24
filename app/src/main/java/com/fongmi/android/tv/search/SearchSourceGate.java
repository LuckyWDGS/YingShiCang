package com.fongmi.android.tv.search;

import com.fongmi.android.tv.bean.Site;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Main-thread aggregate-search startup recovery, without changing source preferences: which sources are asked, once they
 * are there, and again when a configuration loaded meanwhile cut the search short.
 */
public final class SearchSourceGate {
    private final Supplier<List<Site>> configuredSites;
    private final LongSupplier revision;
    private final Supplier<String> address;
    private Consumer<List<Site>> pending;
    // The search begun last, and the configuration it was begun in: how often one had been loaded, and its address.
    private Consumer<List<Site>> begun;
    private long begunAt;
    private String begunIn;

    public SearchSourceGate(Supplier<List<Site>> configuredSites, LongSupplier revision, Supplier<String> address) {
        this.configuredSites = configuredSites;
        this.revision = revision;
        this.address = address;
    }

    public void search(Consumer<List<Site>> start) {
        List<Site> sites = configuredSites.get();
        // A real config with every search switch disabled is a final empty list.
        pending = sites.isEmpty() ? start : null;
        begin(start, sites);
    }

    public void configReady() {
        Consumer<List<Site>> start = pending;
        if (start == null) return;
        pending = null;
        // Consume before invoking the search so duplicate/reentrant events cannot
        // restart a completed search or replace its progressively arriving cards.
        begin(start, configuredSites.get());
    }

    private void begin(Consumer<List<Site>> start, List<Site> sites) {
        begun = start;
        begunAt = revision.getAsLong();
        begunIn = address.get();
        start.accept(searchable(sites));
    }

    /**
     * The search begun last has ended. One that a configuration loaded meanwhile cut short is begun again in the sources
     * there now; the page stayed at 搜索(12/80) for good (2026-12-24, found in review). cutShort is told first: true when
     * another configuration is in place, whose sources have none of the cards found so far; false when it is the same one
     * loaded anew, or back after a switch that failed.
     */
    public void searchEnded(Consumer<Boolean> cutShort) {
        if (begun == null || begunAt == revision.getAsLong()) return;
        cutShort.accept(!Objects.equals(begunIn, address.get()));
        search(begun);
    }

    public void cancel() {
        pending = null;
        begun = null;
    }

    public boolean isWaitingForConfig() {
        return pending != null;
    }

    private static List<Site> searchable(List<Site> sites) {
        return sites.stream().filter(Site::isSearchable).toList();
    }
}
