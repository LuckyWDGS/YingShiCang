package com.fongmi.android.tv.source;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.util.List;

public class CatalogTest {

    private static final String BASE = "https://example.com/dir/all.json";

    private static Catalog.Listing read(String json) {
        return Catalog.read(BASE, JsonParser.parseString(json).getAsJsonObject());
    }

    @Test
    public void storeHouseWithSourceNamesIsACatalogOfStores() {
        Catalog.Listing listing = read("{\"storeHouse\":[{\"sourceName\":\"甲仓\",\"sourceUrl\":\"https://a.example/a.json\"},{\"sourceName\":\"乙仓\",\"sourceUrl\":\"https://b.example/b.json\"}]}");
        assertTrue(listing.isCatalog());
        assertFalse(listing.sites());
        assertEquals(List.of(), listing.lines());
        assertEquals(List.of(new Catalog.Entry("甲仓", "https://a.example/a.json"), new Catalog.Entry("乙仓", "https://b.example/b.json")), listing.stores());
    }

    @Test
    public void urlsTakeEitherNamingAndKeepTheirOrder() {
        Catalog.Listing listing = read("{\"urls\":[{\"name\":\"一\",\"url\":\"https://x.example/1.json\"},{\"sourceName\":\"二\",\"sourceUrl\":\"https://x.example/2.json\"},{\"url\":\"https://x.example/3.json\"}]}");
        assertEquals(3, listing.lines().size());
        assertEquals("一", listing.lines().get(0).name());
        assertEquals("二", listing.lines().get(1).name());
        assertEquals("https://x.example/3.json", listing.lines().get(2).url());
        // No name: the file, never the address with its query.
        assertEquals("3", listing.lines().get(2).name());
    }

    @Test
    public void emptyNullRepeatedAndUnusableEntriesAreLeftOutInOrder() {
        Catalog.Listing listing = read("{\"urls\":[{},null,\"text\",{\"url\":\"\"},{\"url\":\"ftp://x.example/a\"},{\"url\":\"https://u:p@x.example/a\"},"
                + "{\"name\":\"好\",\"url\":\"https://x.example/ok.json\"},{\"name\":\"重复\",\"url\":\"https://x.example/ok.json\"},{\"url\":\"https://x.example/with space\"}]}");
        assertEquals(List.of(new Catalog.Entry("好", "https://x.example/ok.json")), listing.lines());
    }

    @Test
    public void relativeEntriesAreTakenAgainstTheCatalogAddress() {
        Catalog.Listing listing = read("{\"urls\":[{\"name\":\"相对\",\"url\":\"sub/a.json\"},{\"name\":\"根\",\"url\":\"/b.json\"}]}");
        assertEquals("https://example.com/dir/sub/a.json", listing.lines().get(0).url());
        assertEquals("https://example.com/b.json", listing.lines().get(1).url());
    }

    @Test
    public void signedQueriesAndHostsJavaUriDoesNotTakeStayAsWritten() {
        String signed = "https://x.example/c.json?sign=a%2Bb&t=1";
        String underscore = "http://a_b.example.com/c.json";
        Catalog.Listing listing = read("{\"urls\":[{\"name\":\"签名\",\"url\":\"" + signed + "\"},{\"name\":\"下划线\",\"url\":\"" + underscore + "\"}]}");
        assertEquals(signed, listing.lines().get(0).url());
        assertEquals(underscore, listing.lines().get(1).url());
    }

    @Test
    public void aConfigurationWithACatalogIsBoth() {
        Catalog.Listing listing = read("{\"sites\":[{\"key\":\"a\"}],\"urls\":[{\"name\":\"一\",\"url\":\"https://x.example/1.json\"}]}");
        assertTrue(listing.sites());
        assertTrue(listing.isCatalog());
    }

    @Test
    public void aPlainConfigurationIsNoCatalog() {
        JsonObject object = JsonParser.parseString("{\"sites\":[{\"key\":\"a\"}]}").getAsJsonObject();
        assertFalse(Catalog.declares(object));
        assertFalse(Catalog.read(BASE, object).isCatalog());
        assertFalse(read("{\"urls\":[{}],\"storeHouse\":[]}").isCatalog());
    }

    @Test
    public void aWrongAnswerIsBounded() {
        StringBuilder json = new StringBuilder("{\"urls\":[");
        for (int i = 0; i < Catalog.MAX_ENTRIES + 50; i++) json.append(i == 0 ? "" : ",").append("{\"url\":\"https://x.example/").append(i).append(".json\"}");
        assertEquals(Catalog.MAX_ENTRIES, read(json.append("]}").toString()).lines().size());
    }

    @Test
    public void longAndControlNamesFallBack() {
        String longName = "名".repeat(80);
        Catalog.Listing listing = read("{\"urls\":[{\"name\":\"" + longName + "\",\"url\":\"https://x.example/a.json\"},{\"name\":\"a\\u0007b\",\"url\":\"https://x.example/index.json\"}]}");
        assertEquals(60, listing.lines().get(0).name().length());
        assertEquals("x.example", listing.lines().get(1).name());
    }
}
