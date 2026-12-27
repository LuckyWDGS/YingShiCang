package com.fongmi.android.tv.player.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.MediaMetadata;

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

    private static Danmaku push(String url) {
        return Danmaku.from(url).origin(Danmaku.PUSH);
    }

    private static PlaySpec own(Danmaku... items) {
        PlaySpec spec = PlaySpec.from("key", "http://127.0.0.1/video", Map.of(), null);
        for (Danmaku item : items) spec.addDanmaku(item);
        return spec;
    }

    @Test
    public void onePickedByHandStaysWhateverArrives() {
        PlaySpec spec = spec();
        Danmaku picked = Danmaku.from("picked", "https://a.example/picked").origin(Danmaku.API);
        assertFalse(spec.pickDanmaku(picked));
        spec.selectDanmaku(Danmaku.from("late", "https://a.example/late").origin(Danmaku.API));
        assertFalse(spec.addDanmaku(push("https://a.example/push")));
        assertEquals(picked, spec.getSelectedDanmaku());
        assertTrue(spec.getSelectedDanmaku().isSelected());
        assertEquals(1, spec.getDanmakus().stream().filter(Danmaku::isSelected).count());
        assertEquals(1, spec.getDanmakus(Danmaku.PUSH).size());
    }

    @Test
    public void anEmptyPickIsNotReplacedAndIsLoadedAnewWhenPickedAgain() {
        PlaySpec spec = spec();
        Danmaku picked = Danmaku.from("picked", "https://a.example/picked").origin(Danmaku.API);
        spec.pickDanmaku(picked);
        assertFalse(spec.replaceEmptyDanmaku());
        assertEquals(picked, spec.getSelectedDanmaku());
        assertTrue(spec.pickDanmaku(picked));
        assertFalse(spec.pickDanmaku(picked));
    }

    @Test
    public void automaticAgainIsNotTheOnePicked() {
        PlaySpec spec = spec();
        spec.pickDanmaku(Danmaku.from("picked", "https://a.example/picked").origin(Danmaku.API));
        assertFalse(spec.resetDanmaku());
        assertFalse(spec.isDanmakuByHand());
        assertEquals(SOURCE.getUrl(), spec.getSelectedDanmaku().getUrl());
        // Nothing but searched ones: to be searched for again.
        PlaySpec searched = own(Danmaku.from("found", API.getUrl()).origin(Danmaku.API));
        searched.pickDanmaku(Danmaku.from("picked", "https://a.example/picked").origin(Danmaku.API));
        searched.resetDanmaku();
        assertNull(searched.getSelectedDanmaku());
    }

    @Test
    public void whatFailedGetsAnotherChanceWhenAutomaticBeginsAnew() {
        PlaySpec spec = spec();
        assertFalse(spec.replaceEmptyDanmaku());
        assertTrue(spec.resetDanmaku());
        assertEquals(SOURCE.getUrl(), spec.getSelectedDanmaku().getUrl());
    }

    @Test
    public void theNextAddressOfTheEpisodeKeepsThePick() {
        PlaySpec before = spec();
        Danmaku picked = Danmaku.from("picked", "https://a.example/picked").origin(Danmaku.API);
        before.pickDanmaku(picked);
        before.addDanmaku(push("https://a.example/push"));
        PlaySpec after = spec();
        after.keepDanmaku(before);
        assertTrue(after.isDanmakuByHand());
        assertEquals(picked, after.getSelectedDanmaku());
        assertEquals(1, after.getDanmakus(Danmaku.PUSH).size());
        // And an episode later nothing of it is left.
        assertFalse(spec().isDanmakuByHand());
    }

    @Test
    public void aSourcesOwnIsKeptUnderTheAddressItHasNow() {
        PlaySpec before = own(Danmaku.from("甲", "http://127.0.0.1/1?old"), Danmaku.from("乙", "http://127.0.0.1/2?old"));
        before.pickDanmaku(before.getDanmakus().get(1));
        PlaySpec after = own(Danmaku.from("乙", "http://127.0.0.1/2?new"), Danmaku.from("甲", "http://127.0.0.1/1?new"));
        after.keepDanmaku(before);
        assertEquals("http://127.0.0.1/2?new", after.getSelectedDanmaku().getUrl());
        assertEquals(2, after.getDanmakus().size());
        // Without names their order is all there is.
        before = own(Danmaku.from(null, "http://127.0.0.1/1?old"), Danmaku.from(null, "http://127.0.0.1/2?old"));
        before.pickDanmaku(before.getDanmakus().get(1));
        after = own(Danmaku.from(null, "http://127.0.0.1/1?new"), Danmaku.from(null, "http://127.0.0.1/2?new"));
        after.keepDanmaku(before);
        assertEquals("http://127.0.0.1/2?new", after.getSelectedDanmaku().getUrl());
    }

    @Test
    public void aPushedOneOnScreenStaysThroughARetry() {
        PlaySpec before = spec();
        before.selectDanmaku(push("https://a.example/push"));
        PlaySpec after = spec();
        after.keepDanmaku(before);
        assertEquals("https://a.example/push", after.getSelectedDanmaku().getUrl());
        assertFalse(after.isDanmakuByHand());
    }

    private static PlaySpec named(String key, String title, String episode) {
        return PlaySpec.from(key, "http://127.0.0.1/video", Map.of(), new MediaMetadata.Builder().setTitle(title).setArtist(episode).build());
    }

    /** One danmaku address for every episode, as some plugins give: what was loaded for the one before is not for the next. */
    @Test
    public void onlyARetryOrAnotherQualityIsTheSameEpisode() {
        PlaySpec fifth = named("key", "某剧", "第5集");
        assertTrue(fifth.isSameEpisode(fifth));
        assertTrue(fifth.isSameEpisode(named("key", "某剧", "第5集")));
        assertFalse(fifth.isSameEpisode(named("key", "某剧", "第6集")));
        assertFalse(fifth.isSameEpisode(named("key", "别的", "第5集")));
        assertFalse(fifth.isSameEpisode(named("other", "某剧", "第5集")));
        assertFalse(fifth.isSameEpisode(null));
        // Without names there is nothing to go by.
        assertFalse(spec().isSameEpisode(spec()));
    }

    @Test
    public void switchedOffByHandIsAChoiceToo() {
        PlaySpec spec = spec();
        spec.toggleDanmaku(spec.getSelectedDanmaku());
        assertNull(spec.getSelectedDanmaku());
        spec.selectDanmaku(Danmaku.from("late", API.getUrl()).origin(Danmaku.API));
        assertNull(spec.getSelectedDanmaku());
        assertFalse(spec.getDanmakus().stream().anyMatch(Danmaku::isSelected));
        spec.toggleDanmaku(spec.getDanmakus().get(0));
        assertEquals(API.getUrl(), spec.getSelectedDanmaku().getUrl());
    }

    /** The search finds the very address the source has: it stays the source's, whoever chooses it. */
    @Test
    public void oneAddressIsOneDanmakuAndTheSourcesOwn() {
        PlaySpec spec = spec();
        spec.addDanmaku(Danmaku.from("api", SOURCE.getUrl()).origin(Danmaku.API));
        spec.selectDanmaku(Danmaku.from("api", SOURCE.getUrl()).origin(Danmaku.API));
        spec.pickDanmaku(Danmaku.from("api", SOURCE.getUrl()).origin(Danmaku.API));
        assertEquals(1, spec.getDanmakus().size());
        assertEquals(Danmaku.SOURCE, spec.getSelectedDanmaku().getOrigin());
        // Automatic again leaves out what the search had found, and not this one.
        spec.resetDanmaku();
        assertEquals(SOURCE.getUrl(), spec.getSelectedDanmaku().getUrl());
        PlaySpec after = spec();
        spec.pickDanmaku(Danmaku.from("api", SOURCE.getUrl()).origin(Danmaku.API));
        after.keepDanmaku(spec);
        assertEquals(1, after.getDanmakus().size());
        assertEquals(Danmaku.SOURCE, after.getSelectedDanmaku().getOrigin());
    }
}
