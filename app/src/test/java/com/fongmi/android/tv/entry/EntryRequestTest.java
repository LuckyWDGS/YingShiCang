package com.fongmi.android.tv.entry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.fongmi.android.tv.entry.EntryRequest.Kind;

import org.junit.Test;

public class EntryRequestTest {

    private static final String SEND = "android.intent.action.SEND", VIEW = "android.intent.action.VIEW", SEARCH = "android.intent.action.SEARCH", MAIN = "android.intent.action.MAIN";

    @Test
    public void sharedTextIsKeptWhole() {
        EntryRequest request = EntryRequest.of(SEND, " 看这个 http://example.test/a.mp4\n", null, "text/plain", null);
        assertEquals(new EntryRequest(Kind.SEND, "看这个 http://example.test/a.mp4", null), request);
    }

    @Test
    public void styledTextCountsAsText() {
        assertEquals("http://example.test/a.mp4", EntryRequest.of(SEND, new StringBuilder("http://example.test/a.mp4"), null, "text/plain", null).text());
    }

    @Test
    public void shareWithoutTextAsksForNothing() {
        assertNull(EntryRequest.of(SEND, null, null, "text/plain", null));
        assertNull(EntryRequest.of(SEND, "  ", null, "text/plain", null));
    }

    @Test
    public void openedAddressKeepsItsType() {
        assertEquals(new EntryRequest(Kind.VIEW, "content://files.test/list", "text/plain"), EntryRequest.of(VIEW, null, "content://files.test/list", "text/plain", null));
        assertEquals(new EntryRequest(Kind.VIEW, "magnet:?xt=urn:btih:0", null), EntryRequest.of(VIEW, null, "magnet:?xt=urn:btih:0", null, null));
        assertNull(EntryRequest.of(VIEW, "http://example.test/a.mp4", null, "video/mp4", null));
    }

    @Test
    public void searchNeedsAWord() {
        assertEquals(new EntryRequest(Kind.SEARCH, "片名", null), EntryRequest.of(SEARCH, null, null, null, "片名"));
        assertNull(EntryRequest.of(SEARCH, null, null, null, ""));
        assertNull(EntryRequest.of(SEARCH, null, null, null, null));
    }

    @Test
    public void iconAsksForNothing() {
        assertNull(EntryRequest.of(MAIN, null, null, null, null));
        assertNull(EntryRequest.of(null, null, null, null, null));
        assertNull(Kind.of(MAIN));
        assertNull(Kind.of(null));
    }

    @Test
    public void otherAppsIntentIsKnownWithoutAnythingInIt() {
        assertEquals(Kind.SEND, Kind.of(SEND));
        assertEquals(Kind.VIEW, Kind.of(VIEW));
        assertEquals(Kind.SEARCH, Kind.of(SEARCH));
    }
}
