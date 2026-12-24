package com.fongmi.android.tv.ui.episode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Episode;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class DetailRowsTest {

    private static Episode episode(String name, String url) {
        return Episode.create(name, url);
    }

    @Test
    public void onlyMoreThanOneLineHasARow() {
        assertFalse(DetailRows.showsLines(0));
        assertFalse(DetailRows.showsLines(1));
        assertTrue(DetailRows.showsLines(2));
        assertTrue(DetailRows.showsLines(6));
    }

    @Test
    public void theRemoteStaysOnItsEpisodeWhenTheCardsArePutInAnew() {
        Episode first = episode("第1集", "a/1"), second = episode("第2集", "a/2"), third = episode("第3集", "a/3");
        assertEquals(1, DetailRows.place(List.of(first, second, third), second, 1));
        // The source's fresh address: the same episode in memory (Flag.refreshEpisodes).
        second.refreshUrl("b/2");
        assertEquals(1, DetailRows.place(List.of(first, second, third), second, 1));
        // 倒序 with a new episode in front: the episode moved, the remote with it.
        assertEquals(2, DetailRows.place(List.of(episode("第4集", "b/4"), third, second, first), second, 1));
    }

    /** The kept copy had 45 episodes in one piece; the source answers 95 and the line is cut into ranges. */
    @Test
    public void theRemotesEpisodeIsLookedForInTheWholeLine() {
        List<Episode> line = new ArrayList<>();
        for (int i = 1; i <= 95; i++) line.add(episode("第" + i + "集", "a/" + i));
        EpisodeRanges ranges = EpisodeRanges.of(line.size());
        Episode last = line.get(44);
        assertEquals(1, DetailRows.range(line, last, ranges));
        assertEquals(14, DetailRows.place(line.subList(ranges.start(1), ranges.end(1)), last, 44));
        assertEquals(0, DetailRows.range(line, line.get(29), ranges));
        assertEquals(3, DetailRows.range(line, line.get(94), ranges));
        assertEquals("not on this line", -1, DetailRows.range(line, episode("第45集", "b/45"), ranges));
        // Still in one piece: the one range there is.
        assertEquals(0, DetailRows.range(line.subList(0, 45), last, EpisodeRanges.of(45)));
    }

    @Test
    public void anEpisodeThatIsGoneLeavesTheRemoteInItsPlace() {
        Episode gone = episode("第3集", "a/3");
        List<Episode> other = List.of(episode("第1集", "b/1"), episode("第2集", "b/2"), episode("第3集", "b/3"));
        assertEquals("another line's third episode", 2, DetailRows.place(other, gone, 2));
        assertEquals("a shorter one: its last", 2, DetailRows.place(other, gone, 7));
        assertEquals("no cards", -1, DetailRows.place(List.of(), gone, 2));
    }
}
