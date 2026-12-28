package com.fongmi.android.tv.discovery;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Which choices of 电影筛选 / 电视筛选 some source of the configuration can be asked for. A choice no source
 * answers ends its round at once with nothing (a platform; a genre or form on sources that declare no such
 * filter), and the panel listed them all: on an iFFALCON TV 17 choices in a row came back empty (3.6.10,
 * 2026-12-02). The panel now lists only the choices found here (user 2026-12-11).
 *
 * A choice is tried alone, every other row on its first choice, so what one row shows does not depend on the
 * others; two choices that each have cards can still have none together. Being asked is not having cards
 * either: a source that declares no region or year is asked and its cards are then matched one by one.
 */
public final class SourceFilterReach {
    private SourceFilterReach() {}

    public static String key(String group, String value) {
        return group + "\0" + value;
    }

    /** @param sources the categories of each source that has answered; the sort and the first choices are not listed. */
    public static Set<String> of(int tab, List<List<SourceDiscoveryPlanner.Category>> sources) {
        Set<String> reach = new HashSet<>();
        for (DiscoveryCatalog.Group group : DiscoveryCatalog.groups(tab)) {
            if (group.key.equals("sort") || group.key.equals("content")) continue;
            for (int i = 1; i < group.options.size(); i++) {
                String value = group.options.get(i).value;
                if (Thread.currentThread().isInterrupted()) return reach;
                if (reached(tab, group.key, value, sources)) reach.add(key(group.key, value));
            }
        }
        return reach;
    }

    /**
     * What to list before a round has ended: every choice, as ever, but 短剧 only once a source that has such a category
     * has answered, so that nobody is promised it whose sources have none. Asked on the main thread, so only the
     * categories of that name are looked into; the kinds of a broad catalog wait for the end of the round.
     */
    public static Set<String> early(int tab, List<List<SourceDiscoveryPlanner.Category>> sources) {
        Set<String> all = new HashSet<>();
        for (DiscoveryCatalog.Group group : DiscoveryCatalog.groups(tab))
            for (DiscoveryCatalog.Option option : group.options) all.add(key(group.key, option.value));
        List<SourceDiscoveryPlanner.Category> named = sources.stream().flatMap(List::stream).filter(SourceDiscoveryPlanner::isShortDrama).toList();
        if (tab == 5 && !reached(tab, "tv_form", DiscoveryCatalog.SHORT_DRAMA, List.of(named))) all.remove(key("tv_form", DiscoveryCatalog.SHORT_DRAMA));
        return all;
    }

    /** The forms of 电视筛选 to list while a source that was left out may still offer some of them. */
    public static Set<String> earlyForms(List<List<SourceDiscoveryPlanner.Category>> sources) {
        Set<String> forms = early(5, sources);
        forms.removeIf(choice -> !choice.startsWith(key("tv_form", "")));
        return forms;
    }

    private static boolean reached(int tab, String group, String value, List<List<SourceDiscoveryPlanner.Category>> sources) {
        DiscoveryCatalog.State state = new DiscoveryCatalog.State(tab);
        state.select(group, value);
        return sources.stream().anyMatch(categories -> !SourceDiscoveryPlanner.plan(state, categories, false).isEmpty());
    }

    /** The choices of a row to list: its first, the one selected, and those within reach. */
    public static boolean listed(Set<String> reach, String group, int index, String value, String selected) {
        return index == 0 || group.equals("sort") || value.equals(selected) || reach.contains(key(group, value));
    }
}
