package com.fongmi.android.tv.api.config;

import org.junit.Test;
import java.io.IOException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class VodConfigFetchTest {
    private static final String URL = "https://config.test/current";
    private static final String JSON = "{\"sites\":[{\"key\":\"chosen\",\"name\":\"源里的真实名称\",\"api\":\"csp_Test\"}]}";
    private String cache(long now) throws Exception { return VodConfigFetch.snapshot(URL, VodConfigFetch.parse(JSON), now); }
    private VodConfigFetch.Transport offline() { return () -> { throw new IOException("offline"); }; }

    @Test public void retryReturnsFreshName() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var loaded = VodConfigFetch.load(URL, null, 100, () -> {
            if (calls.incrementAndGet() == 1) throw new IOException("connection closed");
            return JSON;
        });
        assertFalse(loaded.cached()); assertEquals(2, calls.get());
        assertEquals("源里的真实名称", loaded.object().getAsJsonArray("sites").get(0).getAsJsonObject().get("name").getAsString());
    }
    @Test public void htmlRetriesButNeverBecomesConfiguration() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        assertThrows(IOException.class, () -> VodConfigFetch.load(URL,null,100,() -> { calls.incrementAndGet(); return "<html>unavailable</html>"; }));
        assertEquals(2,calls.get());
    }
    @Test public void offlineUsesExactRecentSuccessfulConfiguration() throws Exception {
        assertTrue(VodConfigFetch.load(URL,cache(100),200,offline()).cached());
        assertThrows(IOException.class, () -> VodConfigFetch.load(URL+"-other",cache(100),200,offline()));
    }
    @Test public void offlineUsesTheLastConfigurationHoweverOld() throws Exception {
        // Four days since the TV was last on, and the address does not answer: still the last configuration.
        var loaded = VodConfigFetch.load(URL, cache(100), 100 + 4 * VodConfigFetch.CACHE_TTL_MS, offline());
        assertTrue(loaded.cached());
        assertTrue(loaded.object().toString().contains("源里的真实名称"));
        // An explicit refusal still wins over a copy of any age.
        assertThrows(IllegalArgumentException.class, () -> VodConfigFetch.load(URL, cache(100), 100 + 4 * VodConfigFetch.CACHE_TTL_MS, () -> "{\"msg\":\"expired\"}"));
    }
    @Test public void futureAndBrokenCachesAreRejected() throws Exception {
        assertThrows(IOException.class, () -> VodConfigFetch.load(URL,cache(100),99,offline()));
        assertThrows(IOException.class, () -> VodConfigFetch.load(URL,"{}",100,offline()));
    }
    @Test public void explicitProviderResponseOrEmptySitesCannotRestoreStaleContent() throws Exception {
        for (String raw : new String[]{"{\"msg\":\"expired\"}","{\"sites\":[]}","{\"sites\":[null]}"}) {
            AtomicInteger calls=new AtomicInteger();
            assertThrows(IllegalArgumentException.class,()->VodConfigFetch.load(URL,cache(100),200,()->{calls.incrementAndGet();return raw;}));
            assertEquals(1,calls.get());
        }
    }
    @Test public void freshSuccessAlwaysWinsOverCache() throws Exception {
        var loaded=VodConfigFetch.load(URL,cache(100),200,()->JSON.replace("源里的真实名称","新的名称"));
        assertFalse(loaded.cached());assertTrue(loaded.object().toString().contains("新的名称"));
    }
    @Test public void cancellationNeverRetriesOrRestoresCache() throws Exception {
        AtomicInteger calls=new AtomicInteger();
        assertThrows(IOException.class,()->VodConfigFetch.load(URL,cache(100),200,()->{calls.incrementAndGet();throw new IOException("Canceled");}));
        assertEquals(1,calls.get());
        try {
            Thread.currentThread().interrupt();
            assertThrows(CancellationException.class,()->VodConfigFetch.load(URL,null,100,()->JSON));
        } finally { Thread.interrupted(); }
    }
    @Test public void startsFromARecentSavedCopyOfTheSameAddressOnly() throws Exception {
        assertNotNull(VodConfigFetch.saved(URL, cache(100), 200));
        assertNull(VodConfigFetch.saved(URL + "-other", cache(100), 200));
        assertNull(VodConfigFetch.saved(URL, cache(100), 100 + VodConfigFetch.CACHE_TTL_MS));
        assertNull(VodConfigFetch.saved(URL, null, 200));
        assertNull(VodConfigFetch.saved(URL, "", 200));
    }
    @Test public void backgroundCheckSortsTheAnswer() throws Exception {
        var saved = VodConfigFetch.parse(JSON);
        assertEquals(VodConfigFetch.Refresh.SAME, VodConfigFetch.refresh(saved, () -> JSON).kind());
        var changed = VodConfigFetch.refresh(saved, () -> JSON.replace("源里的真实名称", "新的名称"));
        assertEquals(VodConfigFetch.Refresh.CHANGED, changed.kind());
        assertTrue(changed.fresh().toString().contains("新的名称"));
        assertEquals(VodConfigFetch.Refresh.UNREACHABLE, VodConfigFetch.refresh(saved, offline()).kind());
        assertEquals(VodConfigFetch.Refresh.UNREACHABLE, VodConfigFetch.refresh(saved, () -> "<html>unavailable</html>").kind());
        assertEquals(VodConfigFetch.Refresh.UNREACHABLE, VodConfigFetch.refresh(saved, () -> { throw new IOException("Canceled"); }).kind());
        for (String raw : new String[]{"{\"msg\":\"expired\"}", "{\"sites\":[]}"})
            assertEquals(VodConfigFetch.Refresh.REFUSED, VodConfigFetch.refresh(saved, () -> raw).kind());
        assertEquals(VodConfigFetch.Refresh.REFUSED, VodConfigFetch.refresh(saved, () -> { throw new IllegalArgumentException("配置请求失败 HTTP 404"); }).kind());
    }
    @Test public void theSavedCopyStandingInSaysWhy() throws Exception {
        var loaded = VodConfigFetch.load(URL, cache(100), 200, () -> { throw ConfigFailure.httpUnavailable(503); });
        assertTrue(loaded.cached());
        assertEquals("http_503", ConfigFailure.kind(loaded.failure()));
        assertNull(VodConfigFetch.load(URL, null, 100, () -> JSON).failure());
    }
    @Test public void refusalsAndBackgroundChecksNameTheirKind() throws Exception {
        var refused = assertThrows(IllegalArgumentException.class, () -> VodConfigFetch.parse("{\"msg\":\"expired\"}"));
        assertEquals("refused", ConfigFailure.kind(refused));
        var html = assertThrows(IOException.class, () -> VodConfigFetch.parse("<html></html>"));
        assertEquals("not_config", ConfigFailure.kind(html));
        assertEquals("no_sites", ConfigFailure.kind(assertThrows(IllegalArgumentException.class, () -> VodConfigFetch.parse("{\"sites\":[]}"))));
        JsonObjectHolder saved = new JsonObjectHolder(VodConfigFetch.parse(JSON));
        var gone = VodConfigFetch.refresh(saved.object, () -> { throw ConfigFailure.httpRefused(404); });
        assertEquals(VodConfigFetch.Refresh.REFUSED, gone.kind());
        assertEquals("http_404", ConfigFailure.kind(gone.failure()));
        var away = VodConfigFetch.refresh(saved.object, () -> { throw new java.net.SocketTimeoutException(); });
        assertEquals(VodConfigFetch.Refresh.UNREACHABLE, away.kind());
        assertEquals("timeout", ConfigFailure.kind(away.failure()));
        assertNull(VodConfigFetch.refresh(saved.object, () -> JSON).failure());
    }
    private record JsonObjectHolder(com.google.gson.JsonObject object) {}
    @Test public void storeHouseIsACatalogAndNoLongerRefusedAsSiteless() throws Exception {
        // #57: a pure storeHouse answered 配置中没有可用站点.
        String stores = "{\"storeHouse\":[{\"sourceName\":\"甲\",\"sourceUrl\":\"https://a.test/a.json\"}]}";
        assertNotNull(VodConfigFetch.parse(stores));
        assertEquals("", VodConfigFetch.snapshot(URL, VodConfigFetch.parse(stores), 100));
        assertThrows(IllegalArgumentException.class, () -> VodConfigFetch.parse("{\"storeHouse\":[]}"));
        assertThrows(IllegalArgumentException.class, () -> VodConfigFetch.parse("{\"urls\":[]}"));
        assertThrows(IllegalArgumentException.class, () -> VodConfigFetch.parse("{\"msg\":\"expired\",\"storeHouse\":[{\"sourceUrl\":\"https://a.test/a.json\"}]}"));
    }
    @Test public void aConfigurationWithACatalogIsKeptAsTheSavedCopy() throws Exception {
        // An empty catalog beside valid sites is a configuration (it was 配置中没有可用线路).
        String both = JSON.replace("{\"sites", "{\"urls\":[],\"sites");
        assertNotNull(VodConfigFetch.parse(both));
        String saved = VodConfigFetch.snapshot(URL, VodConfigFetch.parse(both), 100);
        assertFalse(saved.isEmpty());
        assertNotNull(VodConfigFetch.saved(URL, saved, 200));
    }
    @Test public void depotAndCommentedTvBoxJsonRemainSupported() throws Exception {
        assertNotNull(VodConfigFetch.parse("{\"urls\":[{\"url\":\"https://test/config\"}]}"));
        assertNotNull(VodConfigFetch.parse(JSON.replace("{\"sites", "{\n// TVBox\n\"sites")));
        assertEquals("",VodConfigFetch.snapshot(URL,VodConfigFetch.parse("{\"urls\":[{}]}"),100));
    }
}
