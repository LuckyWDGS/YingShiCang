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
        memory.picked(SLOT, choice, choice);
        assertEquals(Shown.SAVED, memory.shown(SLOT, choice));
    }

    /** One start on which the kept choice had nothing. */
    private Shown emptyStart(boolean complete) {
        start();
        assertTrue(memory.onTrial(SLOT, true));
        memory.aside(SLOT, ALL, "comedy", complete, false);
        return memory.shown(SLOT, ALL);
    }

    @Test public void aPickIsKeptOnceItsCardsAreThereAndOpensTheNextStart() {
        assertEquals("", memory.open(SLOT));
        memory.picked(SLOT, "comedy", "comedy");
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
        memory.picked(SLOT, "western 1960", "1960");
        assertEquals("western 1960", memory.open(SLOT));
        assertEquals("comedy", start().open(SLOT));
    }

    @Test public void aPickWhoseCardsHaveNotComeIsStillOneWhenTheTabIsOpenedAgainAndGoesBack() {
        keep("comedy");
        assertNull(memory.pick(SLOT));
        memory.picked(SLOT, "western 1960", "1960");
        // The page is gone and another opens: all of it stands here.
        assertEquals("western 1960", memory.open(SLOT));
        assertEquals("1960", memory.pick(SLOT));
        memory.unpicked(SLOT);
        assertNull(memory.pick(SLOT));
        assertEquals("comedy", memory.open(SLOT));
        assertFalse(memory.onTrial(SLOT, true));
        // Loaded again meanwhile, what it goes back to has yet to show that it still has cards.
        memory.picked(SLOT, "western 1960", "1960");
        memory.loaded(2);
        assertEquals("1960", memory.pick(SLOT));
        memory.unpicked(SLOT);
        assertEquals("comedy", memory.open(SLOT));
        assertTrue(memory.onTrial(SLOT, true));
    }

    @Test public void anEarlyPickWithoutCardsLeavesTheOrderToBeRemembered() {
        // Nothing narrower is kept: the tab was on everything, which stands in for nothing.
        memory.picked(SLOT, "western", "western");
        memory.unpicked(SLOT);
        assertFalse(memory.onTrial(SLOT, false));
        assertEquals("", memory.open(SLOT));
        assertEquals(Shown.USED, memory.shown(SLOT, ALL));
        memory.sorted(SLOT, "all newest");
        assertEquals(Shown.SAVED, memory.shown(SLOT, "all newest"));
        assertEquals("all newest", start().open(SLOT));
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
        memory.aside(SLOT, ALL, "comedy", true, false);
        memory.shown(SLOT, ALL);
        assertEquals(1, memory.misses(SLOT));
        start();
        assertEquals(Shown.USED, memory.shown(SLOT, "comedy"));
        assertEquals(0, memory.misses(SLOT));
    }

    @Test public void withoutCardsUnderEverythingTheChoiceIsBackAndNothingCounts() {
        keep("comedy");
        start();
        memory.aside(SLOT, ALL, "comedy", true, false);
        memory.back(SLOT);
        assertFalse(memory.isAside(SLOT));
        assertTrue(memory.onTrial(SLOT, true));
        assertEquals("comedy", memory.open(SLOT));
        assertEquals(0, memory.misses(SLOT));
    }

    @Test public void everythingChosenByTheUserIsKept() {
        keep("comedy");
        assertFalse(memory.confirmed(SLOT, "comedy", true));
        emptyStart(false);
        assertTrue(memory.confirmed(SLOT, ALL, true));
        assertFalse(memory.confirmed(SLOT, ALL, true));
        assertEquals(ALL, start().open(SLOT));
    }

    @Test public void everythingChosenBeforeItHasCardsIsKeptWithTheFirstOfThem() {
        keep("comedy");
        start();
        memory.aside(SLOT, ALL, "comedy", false, false);
        assertFalse(memory.confirmed(SLOT, ALL, false));
        assertTrue(memory.isAside(SLOT));
        assertEquals("comedy", start().open(SLOT));
        // It has none either: what was kept is in its place again.
        memory.aside(SLOT, ALL, "comedy", false, false);
        memory.confirmed(SLOT, ALL, false);
        memory.back(SLOT);
        assertEquals("comedy", memory.open(SLOT));
        memory.aside(SLOT, ALL, "comedy", false, false);
        memory.confirmed(SLOT, ALL, false);
        memory.sorted(SLOT, "all newest");
        assertEquals("all newest", memory.open(SLOT));
        assertEquals(Shown.SAVED, memory.shown(SLOT, "all newest"));
        assertEquals("all newest", start().open(SLOT));
    }

    @Test public void anotherOrderOfEverythingDoesNotForgetTheChoice() {
        keep("comedy");
        emptyStart(false);
        memory.sorted(SLOT, "all newest");
        assertTrue(memory.isAside(SLOT));
        assertEquals("all newest", memory.open(SLOT));
        assertEquals(Shown.NOTHING_NEW, memory.shown(SLOT, "all newest"));
        assertEquals("comedy", start().open(SLOT));
    }

    @Test public void anotherOrderOfWhatIsOnTrialLeavesItOnTrialAndIsKeptWithItsCards() {
        keep("comedy");
        start();
        memory.sorted(SLOT, "comedy newest");
        assertTrue(memory.onTrial(SLOT, true));
        assertEquals("comedy newest", memory.open(SLOT));
        assertNull(memory.pick(SLOT));
        assertEquals(Shown.SAVED, memory.shown(SLOT, "comedy newest"));
        assertFalse(memory.onTrial(SLOT, true));
        assertEquals("comedy newest", start().open(SLOT));
        // Without cards everything stands in for it as before, and the order it had is the one that stays kept.
        memory.sorted(SLOT, "comedy best");
        memory.loaded(2);
        assertTrue(memory.onTrial(SLOT, true));
        assertEquals("comedy best", memory.open(SLOT));
        memory.aside(SLOT, "all best", "comedy", true, false);
        assertEquals("all best", memory.open(SLOT));
        assertEquals(Shown.ASIDE, memory.shown(SLOT, "all best"));
        assertEquals("comedy newest", start().open(SLOT));
    }

    @Test public void anotherOrderOfAPickLeavesItThePickThatWasMade() {
        keep("comedy");
        memory.picked(SLOT, "western 1960", "1960");
        memory.sorted(SLOT, "western 1960 newest");
        assertEquals("western 1960 newest", memory.open(SLOT));
        assertEquals("1960", memory.pick(SLOT));
        memory.unpicked(SLOT);
        assertEquals("comedy", memory.open(SLOT));
    }

    @Test public void aPickUnderEverythingIsAPickLikeAnyOther() {
        keep("comedy");
        emptyStart(false);
        memory.picked(SLOT, "war", "war");
        assertFalse(memory.isAside(SLOT));
        assertFalse(memory.confirmed(SLOT, "war", true));
        assertEquals("war", memory.open(SLOT));
        memory.unpicked(SLOT);
        assertTrue(memory.isAside(SLOT));
        assertEquals(ALL, memory.open(SLOT));
        keep("war");
        assertEquals("war", start().open(SLOT));
    }

    @Test public void aConfigurationWithoutAChoiceTakesTheLastOneOfAnother() {
        keep("comedy");
        assertEquals("comedy", memory.open(OTHER));
        memory.picked(OTHER, "war", "war");
        memory.shown(OTHER, "war");
        start();
        assertEquals("comedy", memory.open(SLOT));
        assertEquals("war", memory.open(OTHER));
        assertEquals("war", memory.open(FilterMemory.slot("tab_4", "c")));
        assertEquals("", memory.open(FilterMemory.slot("tab_5", "a")));
    }

    @Test public void missesCountForTheChoiceTheyWereCountedFor() {
        keep("comedy");
        for (int i = 0; i < 2; i++) {
            start();
            memory.aside(OTHER, ALL, "comedy", true, false);
            assertEquals(Shown.ASIDE, memory.shown(OTHER, ALL));
        }
        assertEquals(2, memory.misses(OTHER));
        // The other configuration takes over what was picked last, and that is another choice now.
        keep("action");
        start();
        assertEquals("action", memory.open(OTHER));
        assertEquals(0, memory.misses(OTHER));
        memory.aside(OTHER, ALL, "action", true, false);
        assertEquals(Shown.ASIDE, memory.shown(OTHER, ALL));
        assertEquals(1, memory.misses(OTHER));
        assertEquals("action", start().open(OTHER));
        // Its cards end that count, whichever choice it was for.
        assertEquals(Shown.USED, memory.shown(OTHER, "action"));
        keep("comedy");
        assertEquals(0, memory.misses(OTHER));
    }

    @Test public void aCountWithoutItsChoiceIsNone() {
        keep("comedy");
        for (String saved : new String[]{"2", "0", "", "two 1", "x " + Integer.toHexString("comedy".hashCode())}) {
            disk.put(SLOT + "_misses", saved);
            assertEquals(saved, 0, memory.misses(SLOT));
        }
        assertEquals(Shown.ASIDE, emptyStart(true));
        assertEquals(1, memory.misses(SLOT));
    }

    @Test public void theNamesOfWhatGaveWayAreThoseOfItsOwnTab() {
        String series = FilterMemory.slot("tab_5", "a");
        keep("comedy");
        start();
        memory.aside(SLOT, ALL, "喜剧", false, false);
        memory.aside(series, ALL, "电视剧 · 韩国", false, false);
        assertEquals(Shown.ASIDE, memory.shown(SLOT, ALL));
        assertEquals("上次选的「喜剧」暂时没有内容，先显示全部", memory.notice(SLOT, Shown.ASIDE));
        assertEquals("上次选的「电视剧 · 韩国」暂时没有内容，先显示全部", memory.notice(series, Shown.ASIDE));
    }

    @Test public void aChoiceWithoutNamesIsSpokenOfWithoutThem() {
        memory.aside(SLOT, ALL, "", false, false);
        assertEquals("上次选的筛选暂时没有内容，先显示全部", memory.notice(SLOT, Shown.ASIDE));
        assertEquals("上次选的筛选一直没有内容，已改回全部", memory.notice(SLOT, Shown.DROPPED));
        keep("comedy");
        emptyStart(true); emptyStart(true);
        assertEquals(Shown.DROPPED, emptyStart(true));
        assertEquals("上次选的「comedy」一直没有内容，已改回全部", memory.notice(SLOT, Shown.DROPPED));
    }

    @Test public void aPickThatIsGoneIsNoMissOfWhatWasKept() {
        keep("comedy");
        start();
        memory.picked(SLOT, "war", "war");
        memory.aside(SLOT, ALL, "war", true, false);
        assertEquals(Shown.ASIDE, memory.shown(SLOT, ALL));
        assertEquals(0, memory.misses(SLOT));
        assertEquals("comedy", start().open(SLOT));
    }

    @Test public void aNewLoadTriesTheKeptChoiceAgainButLeavesAPick() {
        keep("comedy");
        emptyStart(false);
        memory.loaded(5);
        assertTrue(memory.onTrial(SLOT, true));
        assertEquals("comedy", memory.open(SLOT));
        memory.picked(SLOT, "war", "war");
        memory.loaded(5);
        memory.loaded(6);
        assertEquals("war", memory.open(SLOT));
    }

    /** 短剧 is a form only where a source has it: another configuration does not take it over, its own keeps it. */
    @Test public void whatOnlyOneConfigurationHasStaysWithIt() {
        FilterMemory memory = new FilterMemory(new FilterMemory.Store() {
            @Override public String get(String key) { return disk.get(key); }
            @Override public void put(String key, String value) { disk.put(key, value); }
            @Override public String shared(String choice) { return choice.replace("+short", ""); }
        });
        memory.picked(SLOT, "series+short", "series+short");
        memory.shown(SLOT, "series+short");
        start();
        assertEquals("series+short", this.memory.open(SLOT));
        assertEquals("series", this.memory.open(OTHER));
    }

    @Test public void aKeptChoiceThatLeavesNothingOutIsNotOnTrial() {
        keep("newest");
        start();
        assertFalse(memory.onTrial(SLOT, false));
    }
}
