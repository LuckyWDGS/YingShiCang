package com.fongmi.android.tv.follow;

import static org.junit.Assert.assertEquals;

import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class KeepShelfTest {

    private final KeepShelf shelf = new KeepShelf();
    private final Set<String> news = new HashSet<>();

    private static Keep keep(String site, String id, String name, long time) {
        Keep keep = new Keep();
        keep.setKey(site + "@@@" + id + "@@@1");
        keep.setCid(1);
        keep.setVodName(name);
        keep.setCreateTime(time);
        return keep;
    }

    private static History history(String site, String id, String name, String episode, long position) {
        History history = new History();
        history.setKey(site + "@@@" + id + "@@@1");
        history.setCid(1);
        history.setVodName(name);
        history.setVodRemarks(episode);
        history.setPosition(position);
        history.setDuration(2_400_000);
        return history;
    }

    private static Map<String, String> progress(List<Keep> items, List<History> history) {
        return KeepShelf.progress(items, history, (cid, site) -> site.equals("a"));
    }

    @Test
    public void whatTheOtherDramaOfTheNameWasWatchedOnIsNotSaid() {
        Keep kept = keep("a", "1", "甲", 1);
        History b = history("b", "77", "甲", "第3集", 0), twin = history("a", "2", "甲", "第9集", 0);
        assertEquals(Map.of(), progress(List.of(kept), List.of(b, twin)));
        twin.setCreateTime(Long.MIN_VALUE);
        assertEquals("put aside it still says that there are two", Map.of(), progress(List.of(kept), List.of(b, twin)));
        assertEquals(1, progress(List.of(keep("c", "1", "甲", 1)), List.of(b, history("c", "2", "甲", "第9集", 0))).size());
    }

    private String shown(Keep... items) {
        StringBuilder names = new StringBuilder();
        for (Keep item : shelf.arrange(Arrays.asList(items), item -> news.contains(item.getVodName()))) names.append(item.getVodName());
        return names.toString();
    }

    @Test
    public void whatIsNewComesFirstAndEachPartIsInTheOrderItWasKept() {
        news.add("甲");
        news.add("丙");
        assertEquals("丙甲丁乙", shown(keep("a", "1", "甲", 1), keep("a", "2", "乙", 2), keep("a", "3", "丙", 3), keep("a", "4", "丁", 4)));
    }

    @Test
    public void openedAndSeenACardStaysWhereItWasPressed() {
        news.add("甲");
        Keep one = keep("a", "1", "甲", 1), two = keep("a", "2", "乙", 2), three = keep("a", "3", "丙", 3);
        assertEquals("甲丙乙", shown(one, two, three));
        news.clear();
        news.add("乙");
        assertEquals("甲丙乙", shown(three, two, one));
        // Its source has given it another id meanwhile.
        assertEquals("甲丙乙", shown(three, two, keep("a", "1-new", "甲", 1)));
        // One less, then one kept from the page of the title that was opened.
        assertEquals("甲乙", shown(two, one));
        assertEquals("丁甲乙", shown(two, one, keep("b", "9", "丁", 9)));
        assertEquals("丁甲乙", shown(two, one, keep("b", "9", "丁", 9)));
        assertEquals("opened anew the page tells it again", "乙甲", new KeepShelf().arrange(List.of(one, two), item -> news.contains(item.getVodName())).stream().map(Keep::getVodName).reduce("", String::concat));
    }

    @Test
    public void aCardSaysWhereTheTitleWasLeft() {
        Keep own = keep("a", "1", "甲", 1), film = keep("a", "2", "乙", 2), never = keep("a", "3", "丙", 3);
        Map<String, String> progress = progress(List.of(own, film, never), List.of(history("a", "1", "甲", "12", 1_219_000), history("a", "2", "乙", "乙", 61_000)));
        assertEquals("第12集 · 20:19", progress.get(own.getKey()));
        assertEquals("01:01", progress.get(film.getKey()));
        assertEquals(2, progress.size());
    }

    @Test
    public void watchedOnAnotherSourceItIsFoundByItsName() {
        Keep kept = keep("a", "1", "甲", 1);
        assertEquals("第3集", progress(List.of(kept), List.of(history("b", "77", "甲", "第3集", 0))).get(kept.getKey()));
        assertEquals("another title of that name on the same source", Map.of(), progress(List.of(kept), List.of(history("a", "77", "甲", "第3集", 0))));
        History other = history("b", "77", "甲", "第3集", 0);
        other.setCid(2);
        assertEquals("another configuration", Map.of(), progress(List.of(kept), List.of(other)));
        // Two titles of one name: which of them was watched elsewhere cannot be told.
        Keep twin = keep("a", "2", "甲", 2);
        assertEquals(Map.of(), progress(List.of(kept, twin), List.of(history("b", "77", "甲", "第3集", 0))));
        assertEquals("each by its own row", 1, progress(List.of(kept, twin), List.of(history("a", "2", "甲", "第3集", 0))).size());
        // Kept from two sources both say it.
        assertEquals(2, progress(List.of(kept, keep("c", "5", "甲", 3)), List.of(history("b", "77", "甲", "第3集", 0))).size());
    }
}
