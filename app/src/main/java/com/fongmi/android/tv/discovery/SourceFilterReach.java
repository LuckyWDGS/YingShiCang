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
                DiscoveryCatalog.State state = new DiscoveryCatalog.State(tab);
                state.select(group.key, value);
                for (List<SourceDiscoveryPlanner.Category> categories : sources) {
                    if (Thread.currentThread().isInterrupted()) return reach;
                    if (SourceDiscoveryPlanner.plan(state, categories, false).isEmpty()) continue;
                    reach.add(key(group.key, value));
                    break;
                }
            }
        }
        return reach;
    }

    /** The choices of a row to list: its first, the one selected, and those within reach (all of them while reach is unknown). */
    public static boolean listed(Set<String> reach, String group, int index, String value, String selected) {
        return reach == null || index == 0 || group.equals("sort") || value.equals(selected) || reach.contains(key(group, value));
    }
}
