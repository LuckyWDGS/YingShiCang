package com.fongmi.android.tv.ui.source;

import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Value;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.ui.source.SourcePage.Outcome;
import com.fongmi.android.tv.ui.source.SourcePage.Settled;
import com.google.gson.Gson;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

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
        assertNull("No first cards any more, as many tabs", page.refreshed(page(List.of(), type("", "首页"), type("1", "电影"))));
    }

    /** Signed in, a source offered other areas: the page went on with the ones from before. */
    @Test
    public void aRefreshBringsItsFilters() {
        SourcePage page = page(List.of(card("login")), filtered("1", filter("area", null, "a", "b")), filtered("2", filter("year", null, "1")));
        SourcePage refreshed = page.refreshed(page(List.of(card("login")), filtered("1", filter("area", null, "a", "c")), filtered("2", filter("year", null, "1"))));
        assertEquals("[a, c]", values(refreshed.getFilters("1").get(0)));
        assertEquals("The lists already made are of this tab", "[a, c]", values(SourcePage.filters(page.getTabs().get(1)).get(0)));
        assertEquals(List.of(page.getTabs().get(1)), refreshed.getRefiltered());
        assertEquals("Nothing new the next time", List.of(), refreshed.refreshed(page(List.of(card("login")), filtered("1", filter("area", null, "a", "c")), filtered("2", filter("year", null, "1")))).getRefiltered());
        assertEquals("Filters it had not", 1, page.refreshed(page(List.of(card("login")), filtered("1", filter("area", null, "a", "c")), filtered("2", filter("year", null, "1"), filter("class", null, "x")))).getRefiltered().size());
        assertEquals("None any more", 0, page.refreshed(page(List.of(card("login")), type("1", "1"), type("2", "2"))).getFilters("1").size());
    }

    @Test
    public void filtersAreTheSameWhenTheyOfferTheSame() {
        List<Filter> filters = List.of(filter("area", "a", "a", "b"));
        assertTrue(SourcePage.same(filters, List.of(filter("area", "a", "a", "b"))));
        assertFalse("A value", SourcePage.same(filters, List.of(filter("area", "a", "a", "c"))));
        assertFalse("A value more", SourcePage.same(filters, List.of(filter("area", "a", "a", "b", "c"))));
        assertFalse("The default", SourcePage.same(filters, List.of(filter("area", "b", "a", "b"))));
        assertFalse("The key", SourcePage.same(filters, List.of(filter("region", "a", "a", "b"))));
        assertFalse("One more", SourcePage.same(filters, List.of(filter("area", "a", "a", "b"), filter("year", null, "1"))));
        Filter renamed = new Gson().fromJson("{\"key\":\"area\",\"init\":\"a\",\"value\":[{\"n\":\"甲\",\"v\":\"a\"},{\"n\":\"b\",\"v\":\"b\"}]}", Filter.class);
        assertFalse("What it is called", SourcePage.same(filters, List.of(renamed)));
    }

    @Test
    public void aChoiceStaysWhileItCanStillBeMade() {
        List<Filter> before = List.of(filter("area", null, "a", "b"), filter("year", null, "1", "2"));
        List<Filter> now = List.of(filter("area", null, "b", "c"), filter("year", null, "3"));
        assertEquals(Map.of("area", "b"), SourcePage.choices(Map.of("area", "b", "year", "2"), before, now));
        assertEquals("The filter is gone", Map.of(), SourcePage.choices(Map.of("area", "a"), before, List.of(filter("year", null, "1"))));
        assertEquals("Handed down to a folder, whose list has no such filter", Map.of("sort", "new"), SourcePage.choices(Map.of("sort", "new", "area", "a"), before, now));
    }

    @Test
    public void whereNothingWasChosenTheNewDefaultStands() {
        List<Filter> before = List.of(filter("area", "a", "a", "b"));
        List<Filter> now = List.of(filter("area", "c", "a", "b", "c"));
        assertEquals("The old default was not picked", Map.of("area", "c"), SourcePage.choices(Map.of("area", "a"), before, now));
        assertEquals("What was picked stays", Map.of("area", "b"), SourcePage.choices(Map.of("area", "b"), before, now));
        assertEquals("The default given up stays given up", Map.of(), SourcePage.choices(Map.of(), before, now));
        assertEquals("A pick that is gone", Map.of("area", "c"), SourcePage.choices(Map.of("area", "b"), before, List.of(filter("area", "c", "a", "c"))));
        assertEquals("No default any more", Map.of(), SourcePage.choices(Map.of("area", "a"), before, List.of(filter("area", null, "a", "b"))));
        assertEquals("A filter that is new", Map.of("area", "a", "year", "1"), SourcePage.choices(Map.of("area", "a"), before, List.of(filter("area", "a", "a", "b"), filter("year", "1", "1"))));
    }

    /** The end of a load that came after the page had given up waiting changed nothing: 重试 had to be pressed. */
    @Test
    public void aLoadThatEndsLateStillOpensThePage() {
        assertEquals(Settled.CHANGED, SourcePage.settled(true, false, new Site(), Site.get("a", "a")));
    }

    @Test
    public void aSwitchThatFailsLeavesThePageAndAnyOtherLoadMakesItAnew() {
        Site shown = Site.get("a", "a");
        assertEquals(Settled.KEPT, SourcePage.settled(true, false, shown, shown));
        assertEquals("Another source with the same key", Settled.CHANGED, SourcePage.settled(true, false, shown, Site.get("a", "a")));
        assertEquals("No such source any more", Settled.CHANGED, SourcePage.settled(true, false, shown, new Site()));
        assertEquals(Settled.NO_CONFIG, SourcePage.settled(false, false, shown, new Site()));
    }

    /** An older load ending meanwhile, or 45 s gone by, took the page away that the switch, failing, would have left. */
    @Test
    public void aSwitchStillUnderWayDecidesNothing() {
        Site shown = Site.get("a", "a");
        assertEquals(Settled.SWITCHING, SourcePage.settled(false, true, shown, new Site()));
        assertEquals("Its sources are there, the rest of it is not yet", Settled.CHANGED, SourcePage.settled(true, true, shown, Site.get("a", "a")));
    }

    private static Class filtered(String id, Filter... filters) {
        Class type = type(id, id);
        type.setFilters(List.of(filters));
        return type;
    }

    private static Filter filter(String key, String init, String... values) {
        String items = String.join(",", Arrays.stream(values).map(value -> "{\"n\":\"" + value + "\",\"v\":\"" + value + "\"}").toList());
        return new Gson().fromJson("{\"key\":\"" + key + "\"," + (init == null ? "" : "\"init\":\"" + init + "\",") + "\"value\":[" + items + "]}", Filter.class);
    }

    private static String values(Filter filter) {
        return filter.getValue().stream().map(Value::getV).toList().toString();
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
