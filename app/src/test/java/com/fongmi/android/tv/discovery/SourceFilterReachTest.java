package com.fongmi.android.tv.discovery;

import static com.fongmi.android.tv.discovery.SourceDiscoveryPlanner.Category;
import static com.fongmi.android.tv.discovery.SourceDiscoveryPlanner.Choice;
import static com.fongmi.android.tv.discovery.SourceDiscoveryPlanner.Facet;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Set;

public class SourceFilterReachTest {
    private static Facet facet(String key, String label, String... labels) {
        List<Choice> choices = new java.util.ArrayList<>();
        for (String name : labels) choices.add(new Choice(name, name));
        return new Facet(key, label, labels[0], choices);
    }

    private static Category category(String name, Facet... facets) {
        return new Category(name, name, List.of(facets));
    }

    private static boolean has(Set<String> reach, String group, String value) {
        return reach.contains(SourceFilterReach.key(group, value));
    }

    /** The sources of the television that came back empty 17 times: plain categories, no filters declared. */
    private static final List<Category> PLAIN = List.of(category("电影"), category("连续剧"), category("综艺"), category("动漫"));

    @Test public void plainSourcesReachNoGenreFormOrPlatform() {
        Set<String> movie = SourceFilterReach.of(4, List.of(PLAIN));
        assertFalse(has(movie, "genre", "喜剧"));
        // A source that declares no region or year is still asked: its cards are matched one by one.
        assertTrue(has(movie, "region", "韩国"));
        assertTrue(has(movie, "year", "2019"));

        Set<String> tv = SourceFilterReach.of(5, List.of(PLAIN));
        assertTrue(has(tv, "type", "电视剧"));
        assertTrue(has(tv, "type", "综艺"));
        assertFalse(has(tv, "tv_form", "古装"));
        assertFalse(has(tv, "show_form", "真人秀"));
        for (String platform : List.of("腾讯视频", "Netflix", "tvN")) assertFalse(has(tv, "platform", platform));
    }

    @Test public void oneSourceThatDeclaresAChoiceIsEnough() {
        List<Category> rich = List.of(
                category("电影", facet("class", "类型", "全部", "喜剧", "动作"), facet("year", "年代", "全部", "2025", "2024")),
                category("电视剧", facet("class", "类型", "全部", "古装"), facet("net", "平台", "全部", "Netflix")));
        Set<String> movie = SourceFilterReach.of(4, List.of(PLAIN, rich));
        assertTrue(has(movie, "genre", "喜剧"));
        assertTrue(has(movie, "genre", "动作"));
        assertFalse(has(movie, "genre", "西部"));
        // The plain source is asked for any year; alone, the rich one would only be for those it lists.
        assertTrue(has(movie, "year", "2019"));
        assertFalse(has(SourceFilterReach.of(4, List.of(rich)), "year", "2019"));
        assertTrue(has(SourceFilterReach.of(4, List.of(rich)), "year", "2025"));

        Set<String> tv = SourceFilterReach.of(5, List.of(PLAIN, rich));
        assertTrue(has(tv, "tv_form", "古装"));
        assertFalse(has(tv, "tv_form", "悬疑"));
        assertTrue(has(tv, "platform", "Netflix"));
        assertFalse(has(tv, "platform", "HBO"));
    }

    @Test public void aSourceWithoutVarietyLeavesTheVarietyRowsOut() {
        Set<String> tv = SourceFilterReach.of(5, List.of(List.of(category("电影"), category("电视剧"))));
        assertTrue(has(tv, "type", "电视剧"));
        assertFalse(has(tv, "type", "综艺"));
        assertFalse(has(tv, "show_form", "真人秀"));
    }

    @Test public void nothingKnownReachesNothingAndTheSortIsNeverJudged() {
        assertEquals(Set.of(), SourceFilterReach.of(5, List.of()));
        assertFalse(has(SourceFilterReach.of(4, List.of(PLAIN)), "sort", "S"));
    }

    @Test public void aRowListsItsFirstItsSelectedAndWhatIsWithinReach() {
        Set<String> reach = Set.of(SourceFilterReach.key("genre", "喜剧"));
        assertTrue(SourceFilterReach.listed(reach, "genre", 0, "", ""));
        assertTrue(SourceFilterReach.listed(reach, "genre", 1, "喜剧", ""));
        assertFalse(SourceFilterReach.listed(reach, "genre", 2, "爱情", ""));
        // The choice in force is never taken from under the user, whatever is found later.
        assertTrue(SourceFilterReach.listed(reach, "genre", 2, "爱情", "爱情"));
        assertTrue(SourceFilterReach.listed(reach, "sort", 2, "S", "U"));
        // Before any source has answered every choice is listed, as it always was.
        assertTrue(SourceFilterReach.listed(null, "platform", 5, "Netflix", ""));
    }
}
