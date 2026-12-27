package com.fongmi.android.tv.ui.source;

import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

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

    private SourcePage(List<Class> tabs, List<Vod> cards, Class home) {
        this.tabs = tabs;
        this.cards = cards;
        this.home = home;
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

    /** This page with the first cards of a later answer, or null when that one has other tabs and is a page of its own. */
    public SourcePage refreshed(SourcePage later) {
        if (tabs.size() != later.tabs.size()) return null;
        for (int i = 0; i < tabs.size(); i++) {
            Class tab = tabs.get(i), other = later.tabs.get(i);
            if (isHome(tab) != later.isHome(other) || !tab.isSameItem(other) || !tab.isSameContent(other)
                    || filters(tab).size() != filters(other).size()) return null;
        }
        return new SourcePage(tabs, later.cards, home);
    }
}
