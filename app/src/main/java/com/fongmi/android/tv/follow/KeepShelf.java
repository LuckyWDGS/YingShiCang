package com.fongmi.android.tv.follow;

import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.SameName;
import com.fongmi.android.tv.utils.PosterLabel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** The favorites page: the order of its cards, and where each title was left. */
public final class KeepShelf {

    // Of the cards as they were first shown, by what a favorite keeps when its source gives the title another id.
    private final Map<String, Integer> places = new HashMap<>();

    /**
     * Those with something new first, the others as they were kept, the last one first. Told once, when the page opens: a
     * title opened from it has nothing new any more when the user is back, and stays where it was pressed. One that was not
     * there before (kept meanwhile) comes on top.
     */
    public List<Keep> arrange(List<Keep> items, Predicate<Keep> news) {
        List<Keep> cards = new ArrayList<>(items);
        cards.sort(Comparator.comparingLong(Keep::getCreateTime).reversed());
        if (places.isEmpty()) cards.sort(Comparator.comparing(item -> !news.test(item)));
        else cards.sort(Comparator.comparingInt(item -> places.getOrDefault(name(item), -1)));
        places.clear();
        for (int i = 0; i < cards.size(); i++) places.put(name(cards.get(i)), i);
        return cards;
    }

    private static String name(Keep item) {
        return item.getCid() + "@" + item.getCreateTime();
    }

    /**
     * 第12集 · 20:19 by the key of the favorite; without an entry for one that was never watched. The history has one row
     * for a title, of the source it was watched on last: with another source it is found by its name, unless the favorites
     * have two of that name from the same source, which are two different titles, or two 短剧 have it (drama: whether a
     * source of a configuration is 短剧漫剧).
     */
    public static Map<String, String> progress(List<Keep> items, List<History> history, BiPredicate<Integer, String> drama) {
        Map<String, History> byKey = new HashMap<>(), byName = new HashMap<>();
        Map<String, List<String>> keys = new HashMap<>();
        for (History item : history) {
            keys.computeIfAbsent(item.getCid() + "@" + clean(item.getVodName()), name -> new ArrayList<>()).add(item.getKey());
            if (item.isAside()) continue;
            byKey.put(item.getCid() + "@" + item.getKey(), item);
            byName.merge(item.getCid() + "@" + clean(item.getVodName()), item, (held, other) -> other.getCreateTime() > held.getCreateTime() ? other : held);
        }
        Map<String, Integer> same = new HashMap<>();
        for (Keep item : items) same.merge(item.getCid() + "@" + item.getSiteKey() + "@" + clean(item.getVodName()), 1, Integer::sum);
        Map<String, String> progress = new HashMap<>();
        for (Keep item : items) {
            History watched = byKey.get(item.getCid() + "@" + item.getKey());
            String title = clean(item.getVodName());
            if (watched == null && !title.isEmpty() && same.get(item.getCid() + "@" + item.getSiteKey() + "@" + title) == 1
                    && !SameName.isShared(item.getKey(), keys.getOrDefault(item.getCid() + "@" + title, List.of()), site -> drama.test(item.getCid(), site))) {
                watched = byName.get(item.getCid() + "@" + title);
                // Of the same source it is another title of that name.
                if (watched != null && watched.getSiteKey().equals(item.getSiteKey())) watched = null;
            }
            String text = watched == null ? "" : PosterLabel.progress(watched.getVodName(), watched.getVodRemarks(), watched.getPosition(), watched.getDuration());
            if (!text.isEmpty()) progress.put(item.getKey(), text);
        }
        return progress;
    }

    private static String clean(String name) {
        return name == null ? "" : name.trim();
    }
}
