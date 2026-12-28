package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class ElsewhereTest {

    private static final long MINUTE = 60_000, NOW = 1_000_000;

    private final List<History> all = new ArrayList<>();

    private History row(int cid, String site, String id, String episode, long position, long time) {
        History row = new History();
        row.setKey(site + "@@@" + id + "@@@" + cid);
        row.setCid(cid);
        row.setVodName("某剧");
        row.setVodRemarks(episode);
        row.setPosition(position);
        row.setDuration(45 * MINUTE);
        row.setCreateTime(time);
        all.add(row);
        return row;
    }

    private static Flag line(String name, String... episodes) {
        Flag flag = new Flag(name);
        for (String episode : episodes) flag.getEpisodes().add(Episode.create(episode, name + "/" + episode));
        return flag;
    }

    private static Flag series(String name, int count) {
        String[] episodes = new String[count];
        for (int i = 0; i < count; i++) episodes[i] = "第" + (i + 1) + "集";
        return line(name, episodes);
    }

    private Elsewhere.Place find(boolean drama, Flag... lines) {
        return Elsewhere.find("here@@@7@@@1", 1, "某剧", drama, List.of(lines), lines[0], all, NOW - 100);
    }

    @Test
    public void theEpisodeOfAnotherConfigurationIsFoundByNameAndNumber() {
        row(2, "there", "9", "12", 20 * MINUTE, NOW);
        Elsewhere.Place place = find(false, series("一", 24));
        assertEquals("第12集", place.episode().getName());
        assertEquals("一", place.line());
        assertFalse(place.surely());
        assertNull("this one's own rows are the history's business", Elsewhere.find("here@@@7@@@2", 2, "某剧", false, List.of(series("一", 24)), series("一", 24), all, 0));
    }

    @Test
    public void theLastWatchedCountsAndTheSameTitleComesFirst() {
        row(2, "there", "9", "第12集", 20 * MINUTE, NOW - 10);
        row(3, "other", "5", "第15集", 20 * MINUTE, NOW);
        assertEquals("第15集", find(false, series("一", 24)).episode().getName());
        row(2, "here", "7", "第9集", 20 * MINUTE, NOW - 50);
        assertEquals("the very same title, though watched longer ago", "第9集", find(false, series("一", 24)).episode().getName());
        assertTrue(find(false, series("一", 24)).surely());
    }

    @Test
    public void nothingIsAskedAboutWhatIsHardlyBegunOverOrLongAgo() {
        History row = row(2, "there", "9", "第1集", MINUTE, NOW);
        assertNull(find(false, series("一", 24)));
        row.setPosition(3 * MINUTE);
        assertEquals("第1集", find(false, series("一", 24)).episode().getName());
        row.setVodRemarks("第24集");
        row.setPosition(45 * MINUTE);
        assertNull("the last one, watched to its end", find(false, series("一", 24)));
        assertEquals("there are more by now", "第24集", find(false, series("一", 30)).episode().getName());
        row.setPosition(20 * MINUTE);
        row.setCreateTime(NOW - 200);
        assertNull(find(false, series("一", 24)));
    }

    @Test
    public void aFilmIsNoEpisodeAndTheOtherWayRound() {
        History row = row(2, "there", "9", "第12集", 20 * MINUTE, NOW);
        assertNull(find(false, line("一", "HD中字")));
        row.setVodRemarks("正片");
        assertEquals("1080P", find(false, line("一", "1080P")).episode().getName());
        assertEquals("HD1280", find(false, line("一", "HD1280")).episode().getName());
        assertNull(find(false, line("一", "第1集")));
        assertNull(find(false, series("一", 24)));
    }

    @Test
    public void anEpisodeThatCannotBeToldIsNotAskedAbout() {
        History row = row(2, "there", "9", "第5集", 20 * MINUTE, NOW);
        assertNull("no such episode here", find(false, series("一", 3)));
        assertNull("two of that number", find(false, line("一", "第4集", "第5集上", "第5集下")));
        row.setVodRemarks("S02E05");
        assertNull("another season", find(false, line("一", "S01E04", "S01E05")));
        assertNull("no word on the season", find(false, series("一", 24)));
        assertEquals("S02E05.mkv", find(false, line("一", "S01E05.mkv", "S02E05.mkv")).episode().getName());
    }

    @Test
    public void anotherLineIsLookedThroughAfterTheOneInHand() {
        row(2, "there", "9", "第12集", 20 * MINUTE, NOW);
        assertEquals("二", find(false, series("一", 3), series("二", 24)).line());
    }

    @Test
    public void twoTitlesOfOneNameAreNotAskedAbout() {
        row(2, "there", "9", "第12集", 20 * MINUTE, NOW);
        row(2, "there", "10", "第3集", 20 * MINUTE, NOW - 1);
        assertNull(find(false, series("一", 24)));
        row(3, "here", "7", "第8集", 20 * MINUTE, NOW - 2);
        assertEquals("but this very one is known", "第8集", find(false, series("一", 24)).episode().getName());
    }

    @Test
    public void aShortDramaIsKnownByItsIdAlone() {
        row(2, "there", "9", "第12集", 20 * MINUTE, NOW);
        assertNull(find(true, series("一", 24)));
        row(3, "duanju", "7", "第30集", MINUTE, NOW - 2);
        assertEquals("the same service under another name", "第30集", find(true, series("一", 93)).episode().getName());
    }

    @Test
    public void rowsPutAsideOrOfAnotherNameSayNothing() {
        row(2, "there", "9", "第12集", 20 * MINUTE, NOW).setCreateTime(Long.MIN_VALUE + NOW);
        row(2, "there", "8", "第12集", 20 * MINUTE, NOW).setVodName("某剧 第二季");
        assertNull(find(false, series("一", 24)));
    }
}
