package com.fongmi.android.tv.search;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RestoredSearchTest {

    @Test
    public void afterACrashThePageWaitsForTheUser() {
        assertTrue(RestoredSearch.waits("12-300", "15-900", false, () -> true));
    }

    @Test
    public void broughtBackOtherwiseItSearchesAsBefore() {
        // Ended in the background.
        assertFalse(RestoredSearch.waits("12-300", "15-900", false, () -> false));
        // The page alone was made anew, in the process that left it: an earlier crash has nothing to do with that.
        assertFalse(RestoredSearch.waits("15-900", "15-900", false, () -> { throw new AssertionError("asked"); }));
        // Left by a version that did not say which process it was.
        assertFalse(RestoredSearch.waits(null, "15-900", false, () -> true));
    }

    @Test
    public void aPageThatWasWaitingStillWaits() {
        assertTrue(RestoredSearch.waits("15-900", "15-900", true, () -> false));
        assertTrue(RestoredSearch.waits("12-300", "15-900", true, () -> false));
    }
}
