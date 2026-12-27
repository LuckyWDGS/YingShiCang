package com.fongmi.android.tv.discovery;

import com.fongmi.android.tv.discovery.FilterMemory.Shown;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class FilterMemoryTest {
    private static final String ALL = "all", SLOT = FilterMemory.slot("tab_4", "a"), OTHER = FilterMemory.slot("tab_4", "b");
    private final Map<String, String> disk = new HashMap<>();
    private FilterMemory memory = start();

    /** The app started anew: only what was written is left. */
    private FilterMemory start() {
        return memory = new FilterMemory(new FilterMemory.Store() {
            @Override public String get(String key) { return disk.get(key); }
            @Override public void put(String key, String value) { disk.put(key, value); }
        });
    }

    private void keep(String choice) {
        memory.picked(SLOT, choice);
        assertEquals(Shown.SAVED, memory.shown(SLOT, choice));
    }

    /** One start on which the kept choice had nothing. */
    private Shown emptyStart(boolean complete) {
        start();
        assertTrue(memory.onTrial(SLOT, true));
        memory.aside(SLOT, ALL, complete, false);
        return memory.shown(SLOT, ALL);
    }

    @Test public void aPickIsKeptOnceItsCardsAreThereAndOpensTheNextStart() {
        assertEquals("", memory.open(SLOT));
        memory.picked(SLOT, "comedy");
        assertTrue(disk.isEmpty());
        assertEquals("comedy", memory.open(SLOT));
        assertEquals(Shown.SAVED, memory.shown(SLOT, "comedy"));
        assertEquals("comedy", start().open(SLOT));
        assertEquals(Shown.USED, memory.shown(SLOT, "comedy"));
        assertEquals(Shown.NOTHING_NEW, memory.shown(SLOT, "comedy"));
        assertFalse(memory.onTrial(SLOT, true));
    }

    @Test public void aPickWithoutCardsIsForgottenWithTheProcess() {
        keep("comedy");
        memory.picked(SLOT, "western 1960");
        assertEquals("western 1960", memory.open(SLOT));
        assertEquals("comedy", start().open(SLOT));
        memory.picked(SLOT, "western 1960");
        memory.unpicked(SLOT, "comedy");
        assertEquals("comedy", memory.open(SLOT));
    }

    @Test public void everythingShownInItsPlaceLeavesWhatWasKeptAlone() {
        keep("comedy");
        assertEquals(Shown.ASIDE, emptyStart(false));
        assertTrue(memory.isAside(SLOT));
        assertEquals(ALL, memory.open(SLOT));
        assertFalse(memory.onTrial(SLOT, true));
        assertEquals(Shown.NOTHING_NEW, memory.shown(SLOT, ALL));
        assertEquals("comedy", start().open(SLOT));
    }

    @Test public void onlyThreeCompleteEmptyStartsForgetAChoice() {
        keep("comedy");
        for (int i = 0; i < 10; i++) assertEquals(Shown.ASIDE, emptyStart(false));
        assertEquals(0, memory.misses(SLOT));
        assertEquals(Shown.ASIDE, emptyStart(true));
        assertEquals(Shown.ASIDE, emptyStart(true));
        assertEquals("comedy", start().open(SLOT));
        assertEquals(Shown.DROPPED, emptyStart(true));
        assertEquals(ALL, start().open(SLOT));
        assertEquals(ALL, memory.open(OTHER));
    }

    @Test public void oneStartCountsOnceAndCardsStartTheCountAnew() {
        keep("comedy");
        emptyStart(true);
        memory.loaded(2);
        memory.aside(SLOT, ALL, true, false);
        memory.shown(SLOT, ALL);
        assertEquals(1, memory.misses(SLOT));
        start();
        assertEquals(Shown.USED, memory.shown(SLOT, "comedy"));
        assertEquals(0, memory.misses(SLOT));
    }

    @Test public void withoutCardsUnderEverythingTheChoiceIsBackAndNothingCounts() {
        keep("comedy");
        start();
        memory.aside(SLOT, ALL, true, false);
        memory.back(SLOT);
        assertFalse(memory.isAside(SLOT));
        assertTrue(memory.onTrial(SLOT, true));
        assertEquals("comedy", memory.open(SLOT));
        assertEquals(0, memory.misses(SLOT));
    }

    @Test public void everythingChosenByTheUserIsKept() {
        keep("comedy");
        assertFalse(memory.confirmed(SLOT, "comedy"));
        emptyStart(false);
        assertTrue(memory.confirmed(SLOT, ALL));
        assertFalse(memory.confirmed(SLOT, ALL));
        assertEquals(ALL, start().open(SLOT));
    }

    @Test public void anotherOrderOfEverythingDoesNotForgetTheChoice() {
        keep("comedy");
        assertFalse(memory.sorted(SLOT, "comedy newest"));
        emptyStart(false);
        assertTrue(memory.sorted(SLOT, "all newest"));
        assertEquals("all newest", memory.open(SLOT));
        assertEquals(Shown.NOTHING_NEW, memory.shown(SLOT, "all newest"));
        assertEquals("comedy", start().open(SLOT));
    }

    @Test public void aPickUnderEverythingIsAPickLikeAnyOther() {
        keep("comedy");
        emptyStart(false);
        memory.picked(SLOT, "war");
        assertFalse(memory.isAside(SLOT));
        assertFalse(memory.confirmed(SLOT, "war"));
        assertEquals("war", memory.open(SLOT));
        memory.unpicked(SLOT, ALL);
        assertTrue(memory.isAside(SLOT));
        assertEquals(ALL, memory.open(SLOT));
        keep("war");
        assertEquals("war", start().open(SLOT));
    }

    @Test public void aConfigurationWithoutAChoiceTakesTheLastOneOfAnother() {
        keep("comedy");
        assertEquals("comedy", memory.open(OTHER));
        memory.picked(OTHER, "war");
        memory.shown(OTHER, "war");
        start();
        assertEquals("comedy", memory.open(SLOT));
        assertEquals("war", memory.open(OTHER));
        assertEquals("war", memory.open(FilterMemory.slot("tab_4", "c")));
        assertEquals("", memory.open(FilterMemory.slot("tab_5", "a")));
    }

    @Test public void aNewLoadTriesTheKeptChoiceAgainButLeavesAPick() {
        keep("comedy");
        emptyStart(false);
        memory.loaded(5);
        assertTrue(memory.onTrial(SLOT, true));
        assertEquals("comedy", memory.open(SLOT));
        memory.picked(SLOT, "war");
        memory.loaded(5);
        memory.loaded(6);
        assertEquals("war", memory.open(SLOT));
    }

    @Test public void aKeptChoiceThatLeavesNothingOutIsNotOnTrial() {
        keep("newest");
        start();
        assertFalse(memory.onTrial(SLOT, false));
    }
}
