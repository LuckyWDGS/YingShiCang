package com.fongmi.android.tv.bean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** The source's own episode list taking the place of the one from the kept copy of the detail. */
public class FlagRefreshTest {

    private static Flag line(String prefix, String... names) {
        Flag flag = new Flag("线路");
        for (int i = 0; i < names.length; i++) flag.getEpisodes().add(Episode.create(names[i], prefix + i));
        return flag;
    }

    private static List<String> names(Flag flag) {
        List<String> names = new ArrayList<>();
        for (Episode episode : flag.getEpisodes()) names.add(episode.getName());
        return names;
    }

    @Test
    public void sameNamesTakeTheFreshAddressAndKeepTheirState() {
        Flag kept = line("old/", "第1集", "第2集", "第3集");
        Episode playing = kept.getEpisodes().get(1);
        kept.toggle(true, playing);
        kept.refreshEpisodes(line("new/", "第1集", "第2集", "第3集", "第4集").getEpisodes(), false);
        assertEquals(List.of("第1集", "第2集", "第3集", "第4集"), names(kept));
        assertSame(playing, kept.getEpisodes().get(1));
        assertTrue(playing.isSelected());
        assertEquals(1, kept.getPosition());
        assertEquals("new/1", playing.getUrl());
        assertTrue("a request made with the kept address is still this episode's", playing.hadUrl("old/1"));
    }

    @Test
    public void twoEpisodesOfOneNameStayTwo() {
        // A drive share holding the same file name in two folders.
        Flag kept = line("old/", "21.mp4", "21.mp4", "22.mp4");
        kept.toggle(true, kept.getEpisodes().get(1));
        kept.refreshEpisodes(line("new/", "21.mp4", "21.mp4", "22.mp4").getEpisodes(), false);
        assertEquals(List.of("21.mp4", "21.mp4", "22.mp4"), names(kept));
        assertEquals("new/0", kept.getEpisodes().get(0).getUrl());
        assertEquals("new/1", kept.getEpisodes().get(1).getUrl());
        assertEquals(1, kept.getPosition());
    }

    @Test
    public void theEpisodePlayingStaysWhenTheSourceNoLongerListsIt() {
        Flag kept = line("old/", "第1集", "预告", "第2集");
        Episode playing = kept.getEpisodes().get(1);
        kept.toggle(true, playing);
        kept.refreshEpisodes(line("new/", "第1集", "第2集").getEpisodes(), false);
        assertEquals(List.of("第1集", "预告", "第2集"), names(kept));
        assertSame(playing, kept.getEpisodes().get(kept.getPosition()));
        assertEquals("old/1", playing.getUrl());
    }

    /** What a play address brings along is added to the list; in 倒序 it goes in front of the episode in hand. */
    @Test
    public void episodesAddedInFrontLeaveTheOneInHandInHand() {
        Flag kept = line("old/", "第3集", "第2集", "第1集");
        Episode playing = kept.getEpisodes().get(1);
        kept.toggle(true, playing);
        kept.mergeEpisodes(line("new/", "第4集", "第5集").getEpisodes(), true);
        assertEquals(List.of("第5集", "第4集", "第3集", "第2集", "第1集"), names(kept));
        assertSame(playing, kept.getEpisodes().get(kept.getPosition()));
        kept.mergeEpisodes(line("later/", "第6集").getEpisodes(), false);
        assertSame(playing, kept.getEpisodes().get(kept.getPosition()));
        // Without an episode in hand there is none to move.
        Flag idle = line("old/", "第1集");
        idle.mergeEpisodes(line("new/", "第2集").getEpisodes(), true);
        assertEquals(-1, idle.getPosition());
    }

    @Test
    public void aReversedListStaysReversed() {
        Flag kept = line("old/", "第3集", "第2集", "第1集");
        kept.toggle(true, kept.getEpisodes().get(0));
        kept.refreshEpisodes(line("new/", "第1集", "第2集", "第3集", "第4集").getEpisodes(), true);
        assertEquals(List.of("第4集", "第3集", "第2集", "第1集"), names(kept));
        assertEquals(1, kept.getPosition());
        assertEquals("new/2", kept.getEpisodes().get(1).getUrl());
    }
}
