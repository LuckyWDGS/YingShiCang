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
        book.read(SUB, B, listing(B, "{\"storeHouse\":[{\"sourceUrl\":\"https://c.example/c.json\"}]}"), null);
        CatalogBook.Candidate candidate = book.candidate(SUB);
        assertNull(candidate.line());
        assertNull(candidate.store());
        assertEquals("仓库里又是仓库，暂不支持", book.find(SUB).store(B).error);
    }
}
