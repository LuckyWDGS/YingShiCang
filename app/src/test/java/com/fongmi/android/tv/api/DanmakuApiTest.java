package com.fongmi.android.tv.api;

import com.fongmi.android.tv.bean.Danmaku;
import com.google.gson.JsonSyntaxException;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

public class DanmakuApiTest {

    @Test
    public void parseItemsDropsEmptyEntriesAndKeepsFirstUrlOnly() {
        List<Danmaku> items = DanmakuApi.parseItems("["
                + "{\"name\":\"first\",\"url\":\"https://a.example/1\"},"
                + "{\"name\":\"duplicate\",\"url\":\"https://a.example/1\"},"
                + "{\"name\":\"empty\",\"url\":\"\"},"
                + "null,"
                + "{\"name\":\"second\",\"url\":\"https://a.example/2\"}] ");
        assertEquals(2, items.size());
        assertEquals("first", items.get(0).getName());
        assertEquals("https://a.example/2", items.get(1).getUrl());
    }

    @Test
    public void parseItemsBoundsLargeResponses() {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < 160; i++) {
            if (i > 0) json.append(',');
            json.append("{\"url\":\"https://a.example/").append(i).append("\"}");
        }
        json.append(']');
        assertEquals(128, DanmakuApi.parseItems(json.toString()).size());
    }

    @Test
    public void episodeNumbersAreReadFromCommonLabels() {
        assertEquals(3, DanmakuMatch.episodeNumber("第3集"));
        assertEquals(3, DanmakuMatch.episodeNumber("第 03 集"));
        assertEquals(13, DanmakuMatch.episodeNumber("第十三集"));
        assertEquals(20, DanmakuMatch.episodeNumber("第二十话"));
        assertEquals(7, DanmakuMatch.episodeNumber("EP07"));
        assertEquals(12, DanmakuMatch.episodeNumber("S01E12"));
        assertEquals(5, DanmakuMatch.episodeNumber("05"));
        assertEquals(8, DanmakuMatch.episodeNumber("某剧 8集"));
        assertEquals(-1, DanmakuMatch.episodeNumber("正片"));
        assertEquals(-1, DanmakuMatch.episodeNumber(null));
    }

    @Test
    public void searchPicksThePlayingEpisodeNotJustTheFirstResult() {
        List<Danmaku> items = List.of(Danmaku.from("公路求生 第1集", "https://a.example/1"),
                Danmaku.from("公路求生 第2集", "https://a.example/2"), Danmaku.from("公路求生 第3集", "https://a.example/3"));
        assertEquals("https://a.example/3", DanmakuMatch.pick(items, "", "第3集").getUrl());
        assertEquals("https://a.example/2", DanmakuMatch.pick(items, "", "02").getUrl());
    }

    @Test
    public void episodesThatAreNotThePlayingOneAreNoDanmakuAtAll() {
        // The first result, episode 1, used to be shown on whatever was playing (user 2026-11-29).
        List<Danmaku> items = List.of(Danmaku.from("公路求生 第1集", "https://a.example/1"),
                Danmaku.from("公路求生 第2集", "https://a.example/2"), Danmaku.from("公路求生 第3集", "https://a.example/3"));
        assertNull(DanmakuMatch.pick(items, "", "第9集"));
        // A title whose own name says nothing, against a list of episodes: another show of that name.
        assertNull(DanmakuMatch.pick(items, "", "正片"));
        assertNull(DanmakuMatch.pick(List.of(Danmaku.from("公路求生 第1集", "https://a.example/1")), "", "第9集"));
    }

    @Test
    public void resultsThatSayNothingOfEpisodesAreTheApisOwnChoice() {
        List<Danmaku> film = List.of(Danmaku.from("某电影", "https://a.example/f"), Danmaku.from("某电影 花絮", "https://a.example/x"));
        assertEquals("https://a.example/f", DanmakuMatch.pick(film, "", "正片").getUrl());
        assertEquals("https://a.example/f", DanmakuMatch.pick(film, "", "第3集").getUrl());
        // A film listed as its only episode.
        assertEquals("https://a.example/1", DanmakuMatch.pick(List.of(Danmaku.from("某电影 第1集", "https://a.example/1")), "", "HD中字").getUrl());
    }

    @Test
    public void aDriveFileIsMatchedByTheNumberInItsName() {
        List<Danmaku> items = List.of(Danmaku.from("某剧 第1集", "https://a.example/1"), Danmaku.from("某剧 第2集", "https://a.example/2"));
        // This class reads no number here; the first result was shown on every file.
        assertEquals(-1, DanmakuMatch.episodeNumber("[1.51GB]02_4K_HDR.mkv"));
        assertEquals(2, DanmakuMatch.wantedNumber("[1.51GB]02_4K_HDR.mkv"));
        assertEquals("https://a.example/2", DanmakuMatch.pick(items, "", "[1.51GB]02_4K_HDR.mkv").getUrl());
        assertNull(DanmakuMatch.pick(items, "", "[1.51GB]07_4K_HDR.mkv"));
        assertEquals(-1, DanmakuMatch.wantedNumber("正片"));
        assertEquals(-1, DanmakuMatch.wantedNumber(null));
    }

    @Test
    public void aVarietyShowIsMatchedByItsDate() {
        List<Danmaku> items = List.of(Danmaku.from("某综艺 20261122期", "https://a.example/22"), Danmaku.from("某综艺 2026-11-29期", "https://a.example/29"));
        assertEquals("20261129", DanmakuMatch.date("2026年11月29日"));
        assertEquals(-1, DanmakuMatch.wantedNumber("20261129期"));
        assertEquals("https://a.example/29", DanmakuMatch.pick(items, "", "20261129期").getUrl());
        assertEquals("https://a.example/22", DanmakuMatch.pick(items, "", "2026.11.22").getUrl());
        // Another day: not the first one listed.
        assertNull(DanmakuMatch.pick(items, "", "20261206期"));
        assertNull(DanmakuMatch.date("某片.2026.1080p"));
    }

    @Test
    public void theLogSaysWhichEpisodeWasWantedAndTakenInNumbersOnly() {
        List<Danmaku> items = List.of(Danmaku.from("公路求生 第1集", "https://a.example/1"), Danmaku.from("公路求生 第3集", "https://a.example/3"));
        assertEquals("empty", DanmakuApi.outcome(List.of(), null, "第3集"));
        assertEquals("found count=2 want=3 got=3", DanmakuApi.outcome(items, items.get(1), "第3集"));
        assertEquals("unmatched count=2 want=9", DanmakuApi.outcome(items, null, "第9集"));
        assertEquals("found count=1 want=- got=-", DanmakuApi.outcome(List.of(Danmaku.from("某电影", "https://a.example/f")), Danmaku.from("某电影", "https://a.example/f"), "正片"));
    }

    @Test
    public void malformedJsonIsRejectedByParser() {
        assertThrows(JsonSyntaxException.class, () -> DanmakuApi.parseItems("{"));
    }

    @Test
    public void missingUrlsAndNullResponseAreEmpty() {
        assertEquals(0, DanmakuApi.parseItems("[{\"name\":\"missing\"},{\"url\":null}]").size());
        assertEquals(0, DanmakuApi.parseItems("null").size());
    }
}
