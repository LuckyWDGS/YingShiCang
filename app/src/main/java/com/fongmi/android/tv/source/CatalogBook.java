package com.fongmi.android.tv.source;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The catalogs the user added (#57, user 2026-12-15), kept apart from the configurations: the address, its stores in
 * the catalog's order and each store's lines (read when first needed), and the line that last worked. Lines become
 * configurations (Config rows, with their history and favourites) only when used, by their address, so a refresh or
 * removing the catalog never deletes one. Pure data, read and written as JSON by CatalogStore.
 * <p>
 * A store that answers stores again is opened in place: the stores it lists follow it in the catalog's list, marked
 * with it as their parent, two levels deep at most (a catalog, its store, a store in that, one more). Addresses already
 * in the list are not added twice, so a store listing itself or its parent ends there. Before, such a store showed
 * 仓库里又是仓库，暂不支持 (2026-12-17, user: 做多仓剩下两块).
 */
public final class CatalogBook {

    /** How deep stores found inside stores go: 0 is a store the catalog lists. */
    public static final int MAX_DEPTH = 2;

    public static final class Line {
        public String name;
        public String url;

        Line() {
        }

        Line(Catalog.Entry entry) {
            this.name = entry.name();
            this.url = entry.url();
        }
    }

    public static final class Store {
        public String name;
        public String url;
        /** Null until read. */
        public List<Line> lines;
        /** The last read's failure, for the screen. */
        public String error;
        /** The store this one was found in; null for a store the catalog lists (or the catalog's own lines). */
        public String parent;

        public boolean isRead() {
            return lines != null;
        }
    }

    public static final class Subscription {
        public String url;
        public String name;
        /** The address also answers a configuration of its own; it then stays a line as well. */
        public boolean sites;
        public List<Store> stores = new ArrayList<>();
        public String lastStore;
        public String lastLine;
        public long time;

        public Store store(String url) {
            for (Store store : stores) if (store.url.equals(url)) return store;
            return null;
        }

        /** 0 for a store the catalog lists, one more for each store it was found in. */
        public int depth(Store store) {
            int depth = 0;
            for (Store at = store; at != null && at.parent != null && depth <= MAX_DEPTH; depth++) at = store(at.parent);
            return depth;
        }

        /** The stores found in this one, then theirs, in the list's order. */
        public List<Store> inside(Store store) {
            return descendants(stores, store.url, 0);
        }
    }

    /** The line to try first, or the store whose lines must be read before one can be named. */
    public record Candidate(Subscription subscription, Store store, Line line) {
    }

    private static final Gson GSON = new Gson();

    private final List<Subscription> items;

    private CatalogBook(List<Subscription> items) {
        this.items = items;
    }

    public static CatalogBook empty() {
        return new CatalogBook(new ArrayList<>());
    }

    public static CatalogBook from(String json) {
        if (json == null || json.isEmpty()) return empty();
        try {
            List<Subscription> items = GSON.fromJson(JsonParser.parseString(json), new TypeToken<List<Subscription>>() {}.getType());
            if (items == null) return empty();
            List<Subscription> clean = new ArrayList<>();
            for (Subscription item : items) {
                if (item == null || item.url == null || item.url.isEmpty()) continue;
                if (item.stores == null) item.stores = new ArrayList<>();
                item.stores.removeIf(store -> store == null || store.url == null);
                clean.add(item);
            }
            return new CatalogBook(clean);
        } catch (RuntimeException e) {
            return empty();
        }
    }

    public String toJson() {
        return GSON.toJson(items);
    }

    public CatalogBook copy() {
        return from(toJson());
    }

    public List<Subscription> subscriptions() {
        return Collections.unmodifiableList(items);
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    public Subscription find(String url) {
        for (Subscription item : items) if (item.url.equals(url)) return item;
        return null;
    }

    /**
     * Adds a catalog, or takes its new listing. A store that is still listed keeps the lines read before (a refresh
     * of the catalog alone does not read every store again); the last working line is kept.
     */
    public Subscription register(String url, String name, Catalog.Listing listing, long now) {
        Subscription item = find(url);
        if (item == null) {
            item = new Subscription();
            item.url = url;
            items.add(item);
        }
        if (name != null && !name.isEmpty()) item.name = name;
        if (item.name == null || item.name.isEmpty()) item.name = Catalog.name("", url);
        item.sites = listing.sites();
        List<Store> stores = new ArrayList<>();
        if (!listing.lines().isEmpty()) {
            // A list of lines is one store: the catalog itself.
            Store own = new Store();
            own.name = item.name;
            own.url = url;
            own.lines = lines(listing.lines());
            stores.add(own);
        }
        Set<String> seen = new LinkedHashSet<>();
        seen.add(url);
        for (Catalog.Entry entry : listing.stores()) {
            if (!seen.add(entry.url())) continue;
            Store old = item.store(entry.url());
            Store store = new Store();
            store.name = entry.name();
            store.url = entry.url();
            store.lines = old == null ? null : old.lines;
            store.error = old == null ? null : old.error;
            stores.add(store);
            // The stores opened inside it stay with it, as they were read.
            if (old != null) for (Store inner : descendants(item.stores, old.url, 0)) if (seen.add(inner.url)) stores.add(inner);
        }
        item.stores = stores;
        item.time = now;
        return item;
    }

    /**
     * What reading one store gave: its lines, (an address that is one configuration) the store itself, or (a store
     * of stores) the stores it lists, opened after it.
     */
    public void read(String subscription, String store, Catalog.Listing listing, String error) {
        Subscription item = find(subscription);
        Store target = item == null ? null : item.store(store);
        if (target == null) return;
        if (error != null) {
            if (target.lines == null) target.lines = new ArrayList<>();
            target.error = error;
            return;
        }
        if (!listing.lines().isEmpty()) {
            close(item, target);
            target.lines = lines(listing.lines());
            target.error = null;
        } else if (listing.sites()) {
            close(item, target);
            Line self = new Line();
            self.name = target.name;
            self.url = target.url;
            target.lines = new ArrayList<>(List.of(self));
            target.error = null;
        } else if (listing.stores().isEmpty()) {
            close(item, target);
            target.lines = new ArrayList<>();
            target.error = "没有可用线路";
        } else if (item.depth(target) >= MAX_DEPTH) {
            close(item, target);
            target.lines = new ArrayList<>();
            target.error = "仓库套得太深，暂不支持";
        } else {
            open(item, target, listing.stores());
        }
    }

    /** The stores a store of stores lists, after it; those read before keep what was read, and their own stores. */
    private static void open(Subscription item, Store target, List<Catalog.Entry> entries) {
        List<Store> before = descendants(item.stores, target.url, 0);
        item.stores.removeAll(before);
        Set<String> taken = new LinkedHashSet<>();
        taken.add(item.url);
        for (Store other : item.stores) taken.add(other.url);
        List<Store> opened = new ArrayList<>();
        for (Catalog.Entry entry : entries) {
            if (item.stores.size() + opened.size() >= Catalog.MAX_ENTRIES) break;
            if (!taken.add(entry.url())) continue;
            Store old = null;
            for (Store candidate : before) if (target.url.equals(candidate.parent) && candidate.url.equals(entry.url())) old = candidate;
            Store store = new Store();
            store.name = entry.name();
            store.url = entry.url();
            store.parent = target.url;
            if (old != null) {
                store.lines = old.lines;
                store.error = old.error;
            }
            opened.add(store);
            if (old != null) for (Store inner : descendants(before, old.url, 0)) if (taken.add(inner.url)) opened.add(inner);
        }
        item.stores.addAll(item.stores.indexOf(target) + 1, opened);
        target.lines = new ArrayList<>();
        // Every store it lists is in the list already (itself, its parent, another store).
        target.error = opened.isEmpty() ? "里面的仓库都已列出" : null;
    }

    /** A store that is no longer a store of stores: what was opened inside it goes. */
    private static void close(Subscription item, Store target) {
        item.stores.removeAll(descendants(item.stores, target.url, 0));
    }

    private static List<Store> descendants(List<Store> stores, String url, int depth) {
        List<Store> result = new ArrayList<>();
        if (depth > MAX_DEPTH) return result;
        for (Store store : stores) {
            if (!url.equals(store.parent)) continue;
            result.add(store);
            result.addAll(descendants(stores, store.url, depth + 1));
        }
        return result;
    }

    /** Forgets the lines read for each store, so the next look reads them again; stores opened inside stay listed. */
    public void forget(String subscription) {
        Subscription item = find(subscription);
        if (item == null) return;
        for (Store store : item.stores) {
            if (store.url.equals(item.url)) continue;
            store.lines = null;
            store.error = null;
        }
    }

    public void remember(String subscription, String store, String line) {
        Subscription item = find(subscription);
        if (item == null) return;
        item.lastStore = store;
        item.lastLine = line;
    }

    /** Only the catalog goes; the lines used from it stay configurations, with their history and favourites. */
    public boolean remove(String subscription) {
        return items.removeIf(item -> item.url.equals(subscription));
    }

    /**
     * The line that last worked while it is still listed; else the first line of the first store that has one. A
     * store not read yet comes back without a line: read it and ask again.
     */
    public Candidate candidate(String subscription) {
        Subscription item = find(subscription);
        if (item == null) return null;
        if (item.lastLine != null) {
            Store last = item.lastStore == null ? null : item.store(item.lastStore);
            Line line = last == null ? null : line(last, item.lastLine);
            if (line != null) return new Candidate(item, last, line);
            // After a refresh the stores are read again: the one that held the last line first.
            if (last != null && !last.isRead()) return new Candidate(item, last, null);
            for (Store store : item.stores) {
                line = line(store, item.lastLine);
                if (line != null) return new Candidate(item, store, line);
            }
        }
        for (Store store : item.stores) {
            if (!store.isRead()) return new Candidate(item, store, null);
            if (!store.lines.isEmpty()) return new Candidate(item, store, store.lines.get(0));
        }
        return new Candidate(item, null, null);
    }

    /** Addresses that are catalogs only: not lines of their own, so not listed among the lines. */
    public Set<String> catalogsOnly() {
        Set<String> result = new LinkedHashSet<>();
        for (Subscription item : items) if (!item.sites) result.add(item.url);
        return result;
    }

    /** Every line address a catalog lists (read so far), so the hand-added group does not show it twice. */
    public Set<String> listedLines() {
        Set<String> result = new LinkedHashSet<>();
        for (Subscription item : items)
            for (Store store : item.stores)
                if (store.lines != null) for (Line line : store.lines) result.add(line.url);
        return result;
    }

    private static Line line(Store store, String url) {
        if (store.lines == null) return null;
        for (Line line : store.lines) if (Objects.equals(line.url, url)) return line;
        return null;
    }

    private static List<Line> lines(List<Catalog.Entry> entries) {
        List<Line> result = new ArrayList<>();
        for (Catalog.Entry entry : entries) result.add(new Line(entry));
        return result;
    }
}
