package com.fongmi.android.tv.follow;

import com.fongmi.android.tv.search.SeasonTitles;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** The one line Home says at the end of a round. */
final class FollowNotice {

    private FollowNotice() {
    }

    /** names: of all followed titles. updated: those with new episodes. out: those with a new season, and which it is. */
    static String text(Map<String, String> names, Collection<String> updated, Map<String, Integer> out) {
        Set<String> all = new HashSet<>(updated);
        all.addAll(out.keySet());
        if (out.isEmpty()) {
            String name = "《" + names.getOrDefault(updated.iterator().next(), "") + "》";
            return all.size() == 1 ? name + "有更新了" : name + "等 " + all.size() + " 部有更新";
        }
        // A new season is the rarer news: it goes first, by the name all seasons share.
        Map.Entry<String, Integer> first = out.entrySet().iterator().next();
        String title = names.getOrDefault(first.getKey(), ""), name = SeasonTitles.keyword(title);
        String said = "《" + (name.isEmpty() ? title : name) + "》出第" + first.getValue() + "季了";
        return all.size() == 1 ? said : said + "，另有 " + (all.size() - 1) + " 部有更新";
    }
}
