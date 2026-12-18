package com.fongmi.android.tv.source;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;

import org.junit.Test;

import java.util.List;
import java.util.Set;

public class CatalogBookTest {

    private static final String SUB = "https://example.com/all.json";
    private static final String A = "https://a.example/a.json";
    private static final String B = "https://b.example/b.json";

    private static Catalog.Listing listing(String base, String json) {
        return Catalog.read(base, JsonParser.parseString(json).getAsJsonObject());
    }

    private static Catalog.Listing stores() {
        return listing(SUB, "{\"storeHouse\":[{\"sourceName\":\"甲仓\",\"sourceUrl\":\"" + A + "\"},{\"sourceName\":\"乙仓\",\"sourceUrl\":\"" + B + "\"}]}");
    }

    private static Catalog.Listing lines(String base, String... urls) {
        StringBuilder json = new StringBuilder("{\"urls\":[");
        for (int i = 0; i < urls.length; i++) json.append(i == 0 ? "" : ",").append("{\"name\":\"线").append(i + 1).append("\",\"url\":\"").append(urls[i]).append("\"}");
        return listing(base, json.append("]}").toString());
    }

    @Test
    public void storesAreReadWhenNeededAndTheFirstLineIsTried() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", stores(), 1);
        CatalogBook.Candidate first = book.candidate(SUB);
        assertEquals(A, first.store().url);
        assertNull(first.line());

        book.read(SUB, A, lines(A, "https://a.example/1.json", "https://a.example/2.json"), null);
        CatalogBook.Candidate next = book.candidate(SUB);
        assertEquals("https://a.example/1.json", next.line().url);
        assertEquals("线1", next.line().name);
    }

    @Test
    public void aStoreThatFailsIsPassedForTheNextOne() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", stores(), 1);
        book.read(SUB, A, null, "连接失败");
        assertEquals("连接失败", book.find(SUB).store(A).error);
        CatalogBook.Candidate candidate = book.candidate(SUB);
        assertEquals(B, candidate.store().url);
        assertNull(candidate.line());
    }

    @Test
    public void aStoreThatIsOneConfigurationIsItsOwnLine() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", stores(), 1);
        book.read(SUB, A, listing(A, "{\"sites\":[{\"key\":\"x\"}]}"), null);
        CatalogBook.Candidate candidate = book.candidate(SUB);
        assertEquals(A, candidate.line().url);
        assertEquals("甲仓", candidate.line().name);
    }

    @Test
    public void theLastWorkingLineComesFirstWhileStillListed() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", lines(SUB, A, B), 1);
        book.remember(SUB, SUB, B);
        assertEquals(B, book.candidate(SUB).line().url);

        book.register(SUB, "订阅", lines(SUB, A), 2);
        assertEquals(A, book.candidate(SUB).line().url);
        assertEquals(B, book.find(SUB).lastLine);
    }

    @Test
    public void aRefreshKeepsTheLinesReadAndTheLastLine() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", stores(), 1);
        book.read(SUB, A, lines(A, "https://a.example/1.json"), null);
        book.remember(SUB, A, "https://a.example/1.json");
        book.register(SUB, "", stores(), 2);
        assertEquals("订阅", book.find(SUB).name);
        assertEquals(1, book.find(SUB).store(A).lines.size());
        assertEquals("https://a.example/1.json", book.candidate(SUB).line().url);

        book.forget(SUB);
        assertNull(book.find(SUB).store(A).lines);
        assertEquals("https://a.example/1.json", book.find(SUB).lastLine);
    }

    @Test
    public void aListOfLinesIsOneStoreNamedAfterTheCatalog() {
        CatalogBook book = CatalogBook.empty();
        CatalogBook.Subscription item = book.register(SUB, "我的订阅", lines(SUB, A, B), 1);
        assertEquals(1, item.stores.size());
        assertEquals(SUB, item.stores.get(0).url);
        assertEquals("我的订阅", item.stores.get(0).name);
        assertEquals(Set.of(SUB), book.catalogsOnly());
        assertEquals(Set.of(A, B), book.listedLines());
    }

    @Test
    public void aCatalogThatIsAConfigurationStaysALine() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", listing(SUB, "{\"sites\":[{\"key\":\"a\"}],\"urls\":[{\"url\":\"" + A + "\"}]}"), 1);
        assertTrue(book.find(SUB).sites);
        assertTrue(book.catalogsOnly().isEmpty());
    }

    @Test
    public void removingACatalogLeavesOthersAndSurvivesJson() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", stores(), 1);
        book.register("https://other.example/o.json", "另一个", lines("https://other.example/o.json", A), 1);
        CatalogBook copy = CatalogBook.from(book.toJson());
        assertEquals(2, copy.subscriptions().size());
        assertNull(copy.find(SUB).store(A).lines);
        assertTrue(copy.remove(SUB));
        assertFalse(copy.remove(SUB));
        assertEquals(List.of("https://other.example/o.json"), copy.subscriptions().stream().map(s -> s.url).toList());
    }

    @Test
    public void unreadableSavedDataIsEmpty() {
        assertTrue(CatalogBook.from("not json").isEmpty());
        assertTrue(CatalogBook.from("").isEmpty());
        assertTrue(CatalogBook.from("[{\"name\":\"no url\"},null]").isEmpty());
    }

    @Test
    public void aCatalogWithNothingUsableHasNoCandidateLine() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", stores(), 1);
        book.read(SUB, A, listing(A, "{\"urls\":[]}"), null);
        book.read(SUB, B, listing(B, "{\"urls\":[]}"), null);
        CatalogBook.Candidate candidate = book.candidate(SUB);
        assertNull(candidate.line());
        assertNull(candidate.store());
        assertEquals("没有可用线路", book.find(SUB).store(B).error);
    }

    private static final String C = "https://c.example/c.json";
    private static final String D = "https://d.example/d.json";

    private static Catalog.Listing storesOf(String base, String... urls) {
        StringBuilder json = new StringBuilder("{\"storeHouse\":[");
        for (int i = 0; i < urls.length; i++) json.append(i == 0 ? "" : ",").append("{\"sourceName\":\"仓").append(i + 1).append("\",\"sourceUrl\":\"").append(urls[i]).append("\"}");
        return listing(base, json.append("]}").toString());
    }

    private static List<String> order(CatalogBook book) {
        return book.find(SUB).stores.stream().map(s -> s.url).toList();
    }

    @Test
    public void aStoreOfStoresOpensItsStoresAfterIt() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", stores(), 1);
        book.read(SUB, A, storesOf(A, C, D), null);
        CatalogBook.Subscription item = book.find(SUB);
        assertEquals(List.of(A, C, D, B), order(book));
        assertEquals(A, item.store(C).parent);
        assertEquals(1, item.depth(item.store(C)));
        assertEquals(0, item.depth(item.store(A)));
        assertTrue(item.store(A).isRead());
        assertNull(item.store(A).error);
        assertEquals(List.of(C, D), item.inside(item.store(A)).stream().map(s -> s.url).toList());

        // The first unread store is the first one inside: it is read next, and its line is tried.
        CatalogBook.Candidate candidate = book.candidate(SUB);
        assertEquals(C, candidate.store().url);
        assertNull(candidate.line());
        book.read(SUB, C, lines(C, "https://c.example/1.json"), null);
        assertEquals("https://c.example/1.json", book.candidate(SUB).line().url);
        assertTrue(book.listedLines().contains("https://c.example/1.json"));
    }

    @Test
    public void storesAlreadyListedAreNotOpenedTwice() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", stores(), 1);
        // Itself, the catalog, a store the catalog lists: nothing new.
        book.read(SUB, A, storesOf(A, A, SUB, B), null);
        assertEquals(List.of(A, B), order(book));
        assertEquals("里面的仓库都已列出", book.find(SUB).store(A).error);
        // A store inside that lists its parent ends there too.
        book.read(SUB, B, storesOf(B, C), null);
        book.read(SUB, C, storesOf(C, B, A), null);
        assertEquals(List.of(A, B, C), order(book));
        assertEquals("里面的仓库都已列出", book.find(SUB).store(C).error);
    }

    @Test
    public void storesGoTwoLevelsDeepAtMost() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", storesOf(SUB, A), 1);
        book.read(SUB, A, storesOf(A, B), null);
        book.read(SUB, B, storesOf(B, C), null);
        book.read(SUB, C, storesOf(C, D), null);
        CatalogBook.Subscription item = book.find(SUB);
        assertEquals(List.of(A, B, C), order(book));
        assertEquals(CatalogBook.MAX_DEPTH, item.depth(item.store(C)));
        assertEquals("仓库套得太深，暂不支持", item.store(C).error);
    }

    @Test
    public void aRefreshKeepsTheStoresOpenedInsideAndWhatTheyRead() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", stores(), 1);
        book.read(SUB, A, storesOf(A, C), null);
        book.read(SUB, C, lines(C, "https://c.example/1.json"), null);
        book.remember(SUB, C, "https://c.example/1.json");

        book.register(SUB, "订阅", stores(), 2);
        assertEquals(List.of(A, C, B), order(book));
        assertEquals(1, book.find(SUB).store(C).lines.size());
        assertEquals("https://c.example/1.json", book.candidate(SUB).line().url);

        // Every store is read again; the one that held the last line comes first.
        book.forget(SUB);
        assertEquals(List.of(A, C, B), order(book));
        assertEquals(C, book.candidate(SUB).store().url);

        // Survives the saved form.
        CatalogBook copy = CatalogBook.from(book.toJson());
        assertEquals(A, copy.find(SUB).store(C).parent);
    }

    @Test
    public void aStoreOfStoresThatTurnsIntoLinesDropsWhatWasOpened() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", stores(), 1);
        book.read(SUB, A, storesOf(A, C, D), null);
        book.read(SUB, A, lines(A, "https://a.example/1.json"), null);
        assertEquals(List.of(A, B), order(book));
        assertEquals("https://a.example/1.json", book.candidate(SUB).line().url);
    }

    @Test
    public void reopeningKeepsWhatTheStoresInsideRead() {
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "订阅", stores(), 1);
        book.read(SUB, A, storesOf(A, C, D), null);
        book.read(SUB, D, lines(D, "https://d.example/1.json"), null);
        book.read(SUB, A, storesOf(A, D), null);
        assertEquals(List.of(A, D, B), order(book));
        assertEquals(1, book.find(SUB).store(D).lines.size());
    }

    @Test
    public void aLiveAddressIsAConfigurationByItsLives() {
        Catalog.Listing live = Catalog.read(SUB, JsonParser.parseString("{\"lives\":[{\"name\":\"直播\"}],\"urls\":[{\"url\":\"" + A + "\"}]}").getAsJsonObject(), "lives");
        assertTrue(live.sites());
        assertTrue(live.isCatalog());
        Catalog.Listing vod = Catalog.read(SUB, JsonParser.parseString("{\"lives\":[{\"name\":\"直播\"}],\"urls\":[{\"url\":\"" + A + "\"}]}").getAsJsonObject());
        assertFalse(vod.sites());
        // A store that answers one live configuration is its own line.
        CatalogBook book = CatalogBook.empty();
        book.register(SUB, "直播订阅", stores(), 1);
        book.read(SUB, A, Catalog.read(A, JsonParser.parseString("{\"lives\":[{\"name\":\"x\"}]}").getAsJsonObject(), "lives"), null);
        assertEquals(A, book.candidate(SUB).line().url);
    }
}
