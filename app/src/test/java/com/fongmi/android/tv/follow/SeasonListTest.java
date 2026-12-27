package com.fongmi.android.tv.follow;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

public class SeasonListTest {

    private static final long NOW = 100_000_000_000L, DAY = SeasonList.CHECK_EVERY_MS;
    private static final SeasonList.Title S1 = title("a"), S2 = title("b"), S3 = title("c");

    private static SeasonList.Title title(String id) {
        return new SeasonList.Title("1@@@ai", id);
    }

    @Test
    public void theFirstLookReportsNothingButTheCardSaysIt() {
        SeasonList list = new SeasonList("");
        assertFalse(list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW));
        assertEquals(2, list.later(S1, Set.of(S1)));
        assertEquals(0, list.untold(S1, Set.of(S1)));
        assertFalse(list.fresh(S1));
        assertTrue(list.links(S1));
    }

    @Test
    public void aSeasonThatComesOutIsAnnouncedOnce() {
        SeasonList list = new SeasonList("");
        list.listed(S1, Map.of(1, "a"), false, NOW);
        assertEquals(0, list.later(S1, Set.of(S1)));
        assertFalse(list.links(S1));
        assertTrue(list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW + DAY));
        assertEquals(2, list.untold(S1, Set.of(S1)));
        list.told(S1, 2);
        assertEquals(0, list.untold(S1, Set.of(S1)));
        assertEquals("the card goes on saying it", 2, list.later(S1, Set.of(S1)));
        assertTrue(list.fresh(S1));
        assertFalse(list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW + 2 * DAY));
        assertEquals(0, list.untold(S1, Set.of(S1)));
        assertTrue(list.fresh(S1));
        // The first season is opened again: the second one is no news any more, but it is still to be watched.
        assertTrue(list.seen(S1));
        assertFalse(list.fresh(S1));
        assertFalse(list.seen(S1));
        assertEquals(2, list.later(S1, Set.of(S1)));
    }

    @Test
    public void onlyTheLastSeasonWatchedSaysThatThereIsAnother() {
        SeasonList list = new SeasonList("");
        list.listed(S2, Map.of(1, "a", 2, "b", 3, "c"), false, NOW);
        assertEquals("the second one is in the history", 0, list.later(S1, Set.of(S1, S2)));
        assertEquals(3, list.later(S2, Set.of(S1, S2)));
        assertEquals("that of another configuration is not this one", 3, list.later(S1, Set.of(S1, new SeasonList.Title("2@@@ai", "b"))));
        assertEquals(0, list.later(S3, Set.of(S3)));
    }

    @Test
    public void aSeriesIsAskedForOnceByItsLastSeason() {
        SeasonList list = new SeasonList("");
        assertEquals(List.of(S1, S2), list.due(List.of(S1, S2), NOW, 5));
        list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW);
        assertEquals(List.of(), list.due(List.of(S1, S2), NOW + DAY - 1, 5));
        assertEquals(List.of(S2), list.due(List.of(S1, S2), NOW + DAY, 5));
        assertEquals(List.of(title("new"), S2), list.due(List.of(S1, S2, title("new")), NOW + DAY, 5));
        assertEquals(List.of(title("new")), list.due(List.of(S1, S2, title("new")), NOW + DAY, 1));
    }

    @Test
    public void whatTheUserFoundAloneIsNoNews() {
        SeasonList list = new SeasonList("");
        list.listed(S1, Map.of(1, "a"), false, NOW);
        // Looked for by hand and watched; the round asks by the second season then.
        assertFalse(list.listed(S2, Map.of(1, "a", 2, "b"), false, NOW + DAY));
        assertEquals(0, list.untold(S2, Set.of(S1, S2)));
        assertEquals(0, list.untold(S1, Set.of(S1, S2)));
    }

    @Test
    public void theRowOnThePageIsTheAnnouncement() {
        SeasonList list = new SeasonList("");
        list.listed(S1, Map.of(1, "a"), false, NOW);
        list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW + DAY);
        assertFalse(list.listed(S1, Map.of(1, "a", 2, "b", 3, "c"), true, NOW + DAY));
        assertEquals(0, list.untold(S1, Set.of(S1)));
        assertFalse(list.listed(S1, Map.of(1, "a", 2, "b", 3, "c"), false, NOW + 2 * DAY));
        assertEquals(3, list.later(S1, Set.of(S1)));
    }

    @Test
    public void aSeasonGoneForADayIsNotShownAndNotNewsWhenBack() {
        SeasonList list = new SeasonList("");
        list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW);
        list.listed(S1, Map.of(1, "a"), false, NOW + DAY);
        assertEquals(0, list.later(S1, Set.of(S1)));
        assertFalse(list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW + 2 * DAY));
        assertEquals(2, list.later(S1, Set.of(S1)));
    }

    @Test
    public void noAnswerChangesNothingAndIsNoFirstLook() {
        SeasonList list = new SeasonList("");
        list.unanswered(S1, NOW, SeasonList.RETRY_MS);
        assertEquals(List.of(), list.due(List.of(S1), NOW + SeasonList.RETRY_MS - 1, 5));
        assertEquals(List.of(S1), list.due(List.of(S1), NOW + SeasonList.RETRY_MS, 5));
        assertFalse(list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW + DAY));
        assertEquals(0, list.untold(S1, Set.of(S1)));
        list.unanswered(S1, NOW + 2 * DAY, DAY);
        assertEquals(2, list.later(S1, Set.of(S1)));
    }

    @Test
    public void newsOfOneSeasonIsNoneOfALaterOneKnownBefore() {
        SeasonList list = new SeasonList("");
        list.listed(S1, Map.of(1, "a"), false, NOW);
        list.listed(S3, Map.of(3, "c"), false, NOW);
        assertTrue(list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW + DAY));
        assertEquals(2, list.untold(S1, Set.of(S1)));
        // The whole of it at last: the third one was there all the time.
        assertFalse(list.listed(S1, Map.of(1, "a", 2, "b", 3, "c"), false, NOW + 2 * DAY));
        assertEquals(3, list.later(S1, Set.of(S1)));
        assertEquals(0, list.untold(S1, Set.of(S1)));
        assertFalse(list.fresh(S1));
        // And with the third one off the list for a day the second is no news again.
        list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW + 3 * DAY);
        assertEquals(2, list.later(S1, Set.of(S1)));
        assertEquals(0, list.untold(S1, Set.of(S1)));
        assertFalse(list.fresh(S1));
    }

    @Test
    public void aSeasonFollowedByItselfIsNoNews() {
        SeasonList list = new SeasonList("");
        list.listed(S1, Map.of(1, "a"), false, NOW);
        list.listed(S2, Map.of(1, "b"), false, NOW);
        assertFalse(list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW + DAY));
        assertFalse(list.fresh(S1));
        assertEquals(2, list.later(S1, Set.of(S1)));
    }

    @Test
    public void itIsKeptOverARestart() {
        SeasonList list = new SeasonList("");
        list.listed(S1, Map.of(1, "a"), false, NOW);
        list.listed(S1, Map.of(1, "a", 2, "b"), false, NOW + DAY);
        SeasonList again = new SeasonList(list.save());
        assertEquals(2, again.untold(S1, Set.of(S1)));
        assertTrue(again.fresh(S1));
        assertTrue(again.links(S2));
        assertEquals(List.of(), again.due(List.of(S1), NOW + DAY, 5));
        assertEquals(List.of(S1), new SeasonList("not json").due(List.of(S1), NOW, 5));
        assertEquals(List.of(S1), new SeasonList("{}").due(List.of(S1), NOW, 5));
        String saved = list.save();
        SeasonList partly = new SeasonList("[{\"place\":\"x\"}," + saved.substring(1));
        assertTrue("one that cannot be read takes no other with it", partly.links(S1));
        assertEquals("the clock moved back", List.of(S1), again.due(List.of(S1), NOW - 30 * DAY, 5));
    }

    @Test
    public void itStaysOfABoundedSize() {
        SeasonList list = new SeasonList("");
        for (int i = 0; i < SeasonList.MAX_SERIES + 20; i++) list.listed(title("t" + i), Map.of(1, "t" + i, 2, "u" + i), false, NOW + i);
        SeasonList again = new SeasonList(list.save());
        assertFalse("the longest not asked for", again.links(title("t0")));
        assertTrue(again.links(title("t" + (SeasonList.MAX_SERIES + 19))));
    }
}
