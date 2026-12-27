package com.fongmi.android.tv.ui.source;

import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Value;
import com.fongmi.android.tv.bean.Vod;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * What VodActivity shows of a source: its tabs and the cards of the first one, 首页. Everything is held here, for one page:
 * categories of two sources often have the same id (1, 2, 3 …), and filters kept by the id alone were the other source's.
 */
public final class SourcePage {

    public enum Outcome {OK, NO_CONFIG, NO_SITE, NO_ANSWER, SKIPPED, MISSING, EMPTY}

    private final List<Class> tabs;
    private final List<Vod> cards;
    // Known by the object: any id or name a tab could be marked with is one a source may use itself.
    private final Class home;
    private final List<Class> refiltered;

    private SourcePage(List<Class> tabs, List<Vod> cards, Class home) {
        this(tabs, cards, home, List.of());
    }

    private SourcePage(List<Class> tabs, List<Vod> cards, Class home, List<Class> refiltered) {
        this.tabs = tabs;
        this.cards = cards;
        this.home = home;
        this.refiltered = refiltered;
    }

    /** The categories a link or a folder names, without anything else of the source. */
    public static SourcePage of(Result result) {
        return new SourcePage(types(result), List.of(), null);
    }

    /** The source's own page. Its first cards come before its categories: what is set up in a source is often there. */
    public static SourcePage of(Result result, String homeName) {
        List<Class> types = types(result);
        List<Vod> cards = present(result.getList());
        if (cards.isEmpty()) return new SourcePage(types, cards, null);
        Class home = new Class();
        home.setTypeName(homeName);
        // A source of files marks its categories as folders; the folders among its first cards are the same kind.
        if (!types.isEmpty() && types.stream().allMatch(Class::isFolder)) home.setTypeFlag("1");
        List<Class> tabs = new ArrayList<>();
        tabs.add(home);
        tabs.addAll(types);
        return new SourcePage(tabs, cards, home);
    }

    /** With their filters closed. Whether they are open is kept in a category: a link's stay with its intent, and a source can send the field. */
    private static List<Class> types(Result result) {
        List<Class> types = present(result.getTypes());
        types.forEach(type -> type.setFilter(false));
        return types;
    }

    private static <T> List<T> present(List<T> items) {
        return items.stream().filter(Objects::nonNull).toList();
    }

    /** What keeps a page from being asked for. */
    public static Outcome before(boolean configured, boolean listed) {
        return !configured ? Outcome.NO_CONFIG : !listed ? Outcome.NO_SITE : Outcome.OK;
    }

    /** What the end of a load of the configuration means for a page. */
    public enum Settled {NO_CONFIG, SWITCHING, KEPT, CHANGED}

    /**
     * {@code shown} is the source the page was made from, {@code now} the one under its key. They are compared as objects:
     * another configuration, or the same loaded again, has another one there; the configuration that comes back when a switch
     * fails still has this one. A page that gave up waiting was made from none, so a load that ends late still opens it.
     * Without sources in use the user's switch can still be under way ({@code switching}), and the page be kept after all: it was
     * an older load that ended, or the switch takes longer than the page waits.
     */
    public static Settled settled(boolean configured, boolean switching, Site shown, Site now) {
        if (!configured) return switching ? Settled.SWITCHING : Settled.NO_CONFIG;
        return shown == now ? Settled.KEPT : Settled.CHANGED;
    }

    /** What to say of an answer: why a plugin has none counts more than that there is none. */
    public Outcome outcome(boolean answered, boolean skipped, boolean missing) {
        if (!isEmpty()) return Outcome.OK;
        if (skipped) return Outcome.SKIPPED;
        if (missing) return Outcome.MISSING;
        return answered ? Outcome.EMPTY : Outcome.NO_ANSWER;
    }

    public boolean isEmpty() {
        return tabs.isEmpty();
    }

    public boolean isHome(Class tab) {
        return tab == home && home != null;
    }

    public List<Class> getTabs() {
        return tabs;
    }

    public List<Vod> getCards() {
        return cards;
    }

    /** The filters of the category with this id; 首页 has no id of its own to be asked by. */
    public List<Filter> getFilters(String typeId) {
        for (Class tab : tabs) if (!isHome(tab) && tab.getTypeId().equals(typeId)) return filters(tab);
        return Collections.emptyList();
    }

    /** The filters of a category that have something to choose. */
    public static List<Filter> filters(Class type) {
        return type.getFilters().stream().filter(item -> item != null && !item.check().getValue().isEmpty()).toList();
    }

    /** The tabs that got other filters with the refresh this page comes from. */
    public List<Class> getRefiltered() {
        return refiltered;
    }

    /**
     * This page with the first cards and the filters of a later answer, or null when that one has other tabs and is a page of
     * its own. The tabs stay the same objects, as the lists already made are of them.
     */
    public SourcePage refreshed(SourcePage later) {
        if (tabs.size() != later.tabs.size()) return null;
        for (int i = 0; i < tabs.size(); i++) {
            Class tab = tabs.get(i), other = later.tabs.get(i);
            if (isHome(tab) != later.isHome(other) || !tab.isSameItem(other) || !tab.isSameContent(other)) return null;
        }
        List<Class> refiltered = new ArrayList<>();
        for (int i = 0; i < tabs.size(); i++) {
            Class tab = tabs.get(i), other = later.tabs.get(i);
            if (same(filters(tab), filters(other))) continue;
            tab.setFilters(other.getFilters());
            refiltered.add(tab);
        }
        return new SourcePage(tabs, later.cards, home, refiltered);
    }

    /** Whether two lists of filters offer the same: the keys, what can be chosen, and what is chosen from the start. */
    public static boolean same(List<Filter> filters, List<Filter> others) {
        if (filters.size() != others.size()) return false;
        for (int i = 0; i < filters.size(); i++) {
            Filter filter = filters.get(i), other = others.get(i);
            if (!Objects.equals(filter.getKey(), other.getKey()) || !Objects.equals(filter.getInit(), other.getInit())
                    || !texts(filter).equals(texts(other))) return false;
        }
        return true;
    }

    private static List<String> texts(Filter filter) {
        return filter.getValue().stream().flatMap(item -> Stream.of(item.getN(), item.getV())).toList();
    }

    /**
     * What a list asks for once the filters {@code before} have given way to {@code now}. A choice stays while it can still
     * be made. Where the user made none, or it is gone, the filter stands where it does in a new list: at its default.
     * {@code chosen} can hold more than the filters here, handed down to a folder; that stays.
     */
    public static HashMap<String, String> choices(Map<String, String> chosen, List<Filter> before, List<Filter> now) {
        HashMap<String, String> choices = new HashMap<>(chosen);
        Map<String, String> defaults = new HashMap<>();
        for (Filter filter : before) {
            defaults.put(filter.getKey(), filter.getInit());
            choices.remove(filter.getKey());
        }
        for (Filter filter : now) {
            String key = filter.getKey(), value = chosen.get(key);
            boolean own = !Objects.equals(value, defaults.get(key));
            // The default, pressed again and so given up, stays given up.
            if (own && value == null) continue;
            if (own && filter.getValue().contains(Value.create(value))) choices.put(key, value);
            else if (filter.getInit() != null) choices.put(key, filter.getInit());
            else choices.remove(key);
        }
        return choices;
    }
}
