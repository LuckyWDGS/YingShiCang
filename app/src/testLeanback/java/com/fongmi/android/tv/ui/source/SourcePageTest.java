package com.fongmi.android.tv.ui.source;

import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.ui.source.SourcePage.Outcome;
import com.google.gson.Gson;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class SourcePageTest {

    @Test
    public void theFirstCardsComeBeforeTheCategories() {
        SourcePage page = page(List.of(card("a")), type("1", "电影"), type("2", "剧集"));
        assertEquals("首页,电影,剧集", names(page));
        assertTrue(page.isHome(page.getTabs().get(0)));
        assertFalse(page.isHome(page.getTabs().get(1)));
        assertEquals(1, page.getCards().size());
    }

    @Test
    public void aSourceOfCardsAloneHasAPageToo() {
        SourcePage page = page(List.of(card("login")));
        assertEquals("首页", names(page));
        assertFalse(page.isEmpty());
    }

    @Test
    public void withoutCardsThereAreOnlyTheCategories() {
        SourcePage page = page(List.of(), type("1", "电影"));
        assertEquals("电影", names(page));
        assertFalse(page.isHome(page.getTabs().get(0)));
        assertFalse(page.isHome(null));
    }

    @Test
    public void noIdOrNameMakesACategoryTheFirstTab() {
        // What the phone and a source could both call it, and the empty id the tab itself has.
        SourcePage page = page(List.of(card("a")), type("home", "首页"), type("", "首页"));
        assertEquals(3, page.getTabs().size());
        assertTrue(page.isHome(page.getTabs().get(0)));
        assertFalse(page.isHome(page.getTabs().get(1)));
        assertFalse(page.isHome(page.getTabs().get(2)));
    }

    @Test
    public void filtersBelongToOnePage() {
        SourcePage first = page(List.of(), type("1", "电影", "class", "area"));
        SourcePage second = page(List.of(), type("1", "音乐"));
        assertEquals(2, first.getFilters("1").size());
        assertEquals(0, second.getFilters("1").size());
        assertEquals("The page behind lost its filters to the one opened from it", 2, first.getFilters("1").size());
    }

    @Test
    public void theFirstTabTakesNoFiltersFromACategoryWithoutAnId() {
        SourcePage page = page(List.of(card("a")), type("", "全部", "class"));
        assertEquals(0, SourcePage.filters(page.getTabs().get(0)).size());
        assertEquals(1, page.getFilters("").size());
        assertEquals(0, page.getFilters("folder of a card").size());
    }

    @Test
    public void aFilterWithNothingToChooseIsNone() {
        Class type = new Gson().fromJson("{\"type_id\":\"1\",\"filters\":[{\"key\":\"class\"},{\"key\":\"area\",\"value\":[]},null,{\"key\":\"year\",\"value\":[null]}]}", Class.class);
        assertEquals(List.<Filter>of(), SourcePage.filters(type));
        assertEquals(List.<Filter>of(), SourcePage.filters(new Class()));
    }

    @Test
    public void emptyPlacesInTheListsAreLeftOut() {
        Result result = Result.list(Arrays.asList(null, card("a")));
        result.setTypes(Arrays.asList(type("1", "电影"), null));
        SourcePage page = SourcePage.of(result, "首页");
        assertEquals("首页,电影", names(page));
        assertEquals(1, page.getCards().size());
        // Nothing but empty places is nothing.
        Result nothing = Result.list(Arrays.asList((Vod) null));
        nothing.setTypes(Arrays.asList((Class) null));
        assertTrue(SourcePage.of(nothing, "首页").isEmpty());
    }

    @Test
    public void aLinkShowsItsCategoryAlone() {
        Result result = Result.list(List.of(card("a")));
        result.setTypes(List.of(type("actor", "某人")));
        assertEquals("某人", names(SourcePage.of(result)));
    }

    /** Marked open without being shown, filters took a press of OK and one of Back that did nothing. */
    @Test
    public void aPageStartsWithItsFiltersClosed() {
        Class sent = new Gson().fromJson("{\"type_id\":\"1\",\"type_name\":\"电影\",\"filter\":true}", Class.class);
        assertTrue("The source's own field is read into it", sent.getFilter());
        assertFalse(page(List.of(), sent).getTabs().get(0).getFilter());
        Result link = new Result();
        link.setTypes(List.of(type("actor", "某人", "class")));
        SourcePage.of(link).getTabs().get(0).setFilter(true);
        assertFalse("The page made again from the same intent", SourcePage.of(link).getTabs().get(0).getFilter());
    }

    @Test
    public void foldersAmongTheFirstCardsOfASourceOfFilesOpenAsFolders() {
        Class drive = new Gson().fromJson("{\"type_id\":\"a\",\"type_name\":\"盘\",\"type_flag\":\"1\"}", Class.class);
        assertTrue(page(List.of(card("a")), drive).getTabs().get(0).isFolder());
        assertFalse(page(List.of(card("a")), drive, type("1", "电影")).getTabs().get(0).isFolder());
        assertFalse(page(List.of(card("a"))).getTabs().get(0).isFolder());
    }

    @Test
    public void theReasonIsSaidRatherThanAnEmptyPageShown() {
        SourcePage nothing = SourcePage.of(Result.empty(), "首页");
        assertEquals(Outcome.EMPTY, nothing.outcome(true, false, false));
        assertEquals(Outcome.NO_ANSWER, nothing.outcome(false, false, false));
        assertEquals(Outcome.MISSING, nothing.outcome(false, false, true));
        assertEquals("A class left out also counts as missing", Outcome.SKIPPED, nothing.outcome(false, true, true));
        assertEquals(Outcome.OK, page(List.of(card("a"))).outcome(true, false, false));
        assertEquals(Outcome.OK, page(List.of(), type("1", "电影")).outcome(true, false, false));
        assertEquals(Outcome.NO_CONFIG, SourcePage.before(false, false));
        assertEquals(Outcome.NO_SITE, SourcePage.before(true, false));
        assertEquals(Outcome.OK, SourcePage.before(true, true));
    }

    @Test
    public void aRefreshWithTheSameTabsOnlyBringsItsCards() {
        SourcePage page = page(List.of(card("login")), type("1", "电影", "class"));
        page.getTabs().get(1).setFilter(true);
        SourcePage refreshed = page.refreshed(page(List.of(card("logout"), card("sync")), type("1", "电影", "class")));
        assertNotNull(refreshed);
        assertEquals(2, refreshed.getCards().size());
        assertSame("The lists already made are of these tabs", page.getTabs().get(1), refreshed.getTabs().get(1));
        assertTrue(refreshed.isHome(page.getTabs().get(0)));
    }

    @Test
    public void aRefreshWithOtherTabsIsAnotherPage() {
        SourcePage page = page(List.of(card("login")), type("1", "电影"));
        assertNull("Signed in: a category more", page.refreshed(page(List.of(card("login")), type("1", "电影"), type("2", "网盘"))));
        assertNull("Another category", page.refreshed(page(List.of(card("login")), type("2", "电影"))));
        assertNull("Another name", page.refreshed(page(List.of(card("login")), type("1", "剧集"))));
        assertNull("Filters it had not", page.refreshed(page(List.of(card("login")), type("1", "电影", "class"))));
        assertNull("No first cards any more, as many tabs", page.refreshed(page(List.of(), type("", "首页"), type("1", "电影"))));
    }

    private static SourcePage page(List<Vod> cards, Class... types) {
        Result result = Result.list(cards);
        result.setTypes(List.of(types));
        return SourcePage.of(result, "首页");
    }

    private static String names(SourcePage page) {
        return String.join(",", page.getTabs().stream().map(Class::getTypeName).toList());
    }

    private static Vod card(String id) {
        return new Gson().fromJson("{\"vod_id\":\"" + id + "\"}", Vod.class);
    }

    private static Class type(String id, String name, String... filters) {
        String keys = String.join(",", Arrays.stream(filters).map(key -> "{\"key\":\"" + key + "\",\"value\":[{\"n\":\"全部\",\"v\":\"\"}]}").toList());
        return new Gson().fromJson("{\"type_id\":\"" + id + "\",\"type_name\":\"" + name + "\",\"filters\":[" + keys + "]}", Class.class);
    }
}
