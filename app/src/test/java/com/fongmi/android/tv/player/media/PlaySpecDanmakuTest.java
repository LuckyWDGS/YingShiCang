package com.fongmi.android.tv.player.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Danmaku;

import org.junit.Test;

import java.util.Map;

public class PlaySpecDanmakuTest {

    private static final Danmaku SOURCE = Danmaku.from("source", "http://127.0.0.1/source");
    private static final Danmaku API = Danmaku.from("api", "https://a.example/api").origin(Danmaku.API);

    private static PlaySpec spec() {
        PlaySpec spec = PlaySpec.from("key", "http://127.0.0.1/video", Map.of(), null);
        spec.selectDanmaku(Danmaku.from("source", SOURCE.getUrl()));
        return spec;
    }

    @Test
    public void theSourcesOwnStaysOnScreenAndTheSearchsWaits() {
        PlaySpec spec = spec();
        assertFalse(spec.addDanmaku(Danmaku.from("api", API.getUrl()).origin(Danmaku.API)));
        assertEquals(SOURCE.getUrl(), spec.getSelectedDanmaku().getUrl());
        assertEquals(Danmaku.SOURCE, spec.getSelectedDanmaku().getOrigin());
        assertEquals(2, spec.getDanmakus().size());
    }

    @Test
    public void anEmptyOneHandsOverToTheNext() {
        PlaySpec spec = spec();
        spec.addDanmaku(Danmaku.from("api", API.getUrl()).origin(Danmaku.API));
        assertTrue(spec.replaceEmptyDanmaku());
        assertEquals(API.getUrl(), spec.getSelectedDanmaku().getUrl());
        assertEquals(Danmaku.API, spec.getSelectedDanmaku().getOrigin());
        // That one empty too: nothing is left, and the first is not gone back to.
        assertFalse(spec.replaceEmptyDanmaku());
        assertEquals(API.getUrl(), spec.getSelectedDanmaku().getUrl());
    }

    @Test
    public void aSearchResultArrivingAfterTheSourcesCameBackEmptyIsShownAtOnce() {
        PlaySpec spec = spec();
        assertFalse(spec.replaceEmptyDanmaku());
        assertTrue(spec.addDanmaku(Danmaku.from("api", API.getUrl()).origin(Danmaku.API)));
        assertEquals(API.getUrl(), spec.getSelectedDanmaku().getUrl());
    }

    @Test
    public void theFirstOneAddedToAPlayWithoutAnyIsShown() {
        PlaySpec spec = PlaySpec.from("key", "http://127.0.0.1/video", Map.of(), null);
        assertFalse(spec.replaceEmptyDanmaku());
        assertTrue(spec.addDanmaku(Danmaku.from("api", API.getUrl())));
        assertEquals(API.getUrl(), spec.getSelectedDanmaku().getUrl());
        // The same address again is not a second one.
        assertFalse(spec.addDanmaku(Danmaku.from("again", API.getUrl())));
        assertEquals(1, spec.getDanmakus().size());
    }
}
