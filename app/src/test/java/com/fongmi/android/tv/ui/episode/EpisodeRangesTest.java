package com.fongmi.android.tv.ui.episode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class EpisodeRangesTest {

    // The TV detail page: an 884dp grid, 4dp between cards, 12dp inside each side of a card.
    private static final int GRID = 884, GAP = 4, PADDING = 24;

    @Test
    public void aLineOfUpToTwoScreensHasNoRanges() {
        assertFalse(EpisodeRanges.of(0, 6).paged());
        assertFalse(EpisodeRanges.of(24, 6).paged());
        // A 40-episode series in six columns is seven rows: shown whole, as before.
        assertFalse(EpisodeRanges.of(40, 6).paged());
        assertFalse(EpisodeRanges.of(48, 6).paged());
        assertTrue(EpisodeRanges.of(49, 6).paged());
        assertFalse(EpisodeRanges.of(32, 4).paged());
        assertTrue(EpisodeRanges.of(33, 4).paged());
        // 12 long-named files (LDPlayer, 2026-11-29) were cut into 1-10 and 11-12.
        assertFalse(EpisodeRanges.of(12, 2).paged());
        assertFalse(EpisodeRanges.of(16, 2).paged());
        assertTrue(EpisodeRanges.of(17, 2).paged());
    }

    @Test
    public void aLineShownWholeIsOneRange() {
        EpisodeRanges ranges = EpisodeRanges.of(40, 6);
        assertEquals(1, ranges.ranges());
        assertEquals(0, ranges.start(0));
        assertEquals(40, ranges.end(0));
        assertEquals(0, ranges.rangeOf(39));
        assertEquals(0, EpisodeRanges.of(0, 6).ranges());
        assertEquals(0, EpisodeRanges.of(0, 6).end(0));
    }

    @Test
    public void aRangeIsFiveRowsOfTheGrid() {
        assertEquals(30, EpisodeRanges.of(80, 6).size());
        assertEquals(20, EpisodeRanges.of(80, 4).size());
        assertEquals(10, EpisodeRanges.of(80, 2).size());
        assertEquals(3, EpisodeRanges.of(80, 6).ranges());
        assertEquals(8, EpisodeRanges.of(80, 2).ranges());
    }

    @Test
    public void pastTwelveRangesARangeDoubles() {
        assertEquals(30, EpisodeRanges.of(360, 6).size());
        assertEquals(12, EpisodeRanges.of(360, 6).ranges());
        // 395 episodes (a user's log, 2026-11-29): 14 ranges of 30 become 7 of 60.
        assertEquals(60, EpisodeRanges.of(395, 6).size());
        assertEquals(7, EpisodeRanges.of(395, 6).ranges());
        assertEquals(60, EpisodeRanges.of(530, 6).size());
        assertEquals(120, EpisodeRanges.of(1000, 6).size());
        assertEquals(20, EpisodeRanges.of(130, 2).size());
        assertEquals(7, EpisodeRanges.of(130, 2).ranges());
    }

    @Test
    public void labelsCountPlacesAndTheLastRangeEndsWithTheList() {
        EpisodeRanges ranges = EpisodeRanges.of(70, 6);
        assertEquals("1-30", ranges.label(0, false));
        assertEquals("31-60", ranges.label(1, false));
        assertEquals("61-70", ranges.label(2, false));
        assertEquals(0, ranges.start(0));
        assertEquals(30, ranges.end(0));
        assertEquals(60, ranges.start(2));
        assertEquals(70, ranges.end(2));
        assertEquals("61-61", EpisodeRanges.of(61, 6).label(2, false));
    }

    @Test
    public void aReversedListReadsFromTheLastEpisodeDown() {
        EpisodeRanges ranges = EpisodeRanges.of(70, 6);
        assertEquals("70-41", ranges.label(0, true));
        assertEquals("40-11", ranges.label(1, true));
        assertEquals("10-1", ranges.label(2, true));
    }

    @Test
    public void anEpisodeIsFoundInItsRange() {
        EpisodeRanges ranges = EpisodeRanges.of(95, 4);
        assertEquals(0, ranges.rangeOf(0));
        assertEquals(0, ranges.rangeOf(19));
        assertEquals(1, ranges.rangeOf(20));
        assertEquals(4, ranges.rangeOf(94));
        // Nothing playing, or a stale place: the first range.
        assertEquals(0, ranges.rangeOf(-1));
        assertEquals(0, ranges.rangeOf(95));
    }

    @Test
    public void columnsAreTheMostThatShowTheWidestLabelWhole() {
        // Six columns leave 120 for the label, four 194, two 416.
        assertEquals(120, EpisodeRanges.labelWidth(GRID, 6, GAP, PADDING));
        assertEquals(194, EpisodeRanges.labelWidth(GRID, 4, GAP, PADDING));
        assertEquals(416, EpisodeRanges.labelWidth(GRID, 2, GAP, PADDING));
        assertEquals(6, EpisodeRanges.columns(60, GRID, GAP, PADDING));
        assertEquals(6, EpisodeRanges.columns(120, GRID, GAP, PADDING));
        assertEquals(4, EpisodeRanges.columns(121, GRID, GAP, PADDING));
        assertEquals(4, EpisodeRanges.columns(194, GRID, GAP, PADDING));
    }

    @Test
    public void aLabelTooWideForFourColumnsGetsTwoNeverThree() {
        // 268 fitted the three columns there used to be.
        assertEquals(2, EpisodeRanges.columns(195, GRID, GAP, PADDING));
        assertEquals(2, EpisodeRanges.columns(268, GRID, GAP, PADDING));
        assertEquals(2, EpisodeRanges.columns(416, GRID, GAP, PADDING));
        // Wider than two columns show: still two, the label scrolls when focused.
        assertEquals(2, EpisodeRanges.columns(900, GRID, GAP, PADDING));
    }
}
