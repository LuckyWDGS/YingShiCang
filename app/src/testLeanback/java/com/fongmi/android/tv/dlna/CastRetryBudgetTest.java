package com.fongmi.android.tv.dlna;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CastRetryBudgetTest {

    private final CastRetryBudget budget = new CastRetryBudget();

    @Test public void anAddressThatNeverPlayedIsNotRetried() {
        assertFalse(budget.take(0));
        budget.ready(1_000);
        budget.reset(); // the next film was cast
        assertFalse(budget.take(2_000));
    }

    @Test public void whatWasPlayingIsRetriedTwiceInARow() {
        budget.ready(0);
        assertTrue(budget.take(30_000));
        assertTrue(budget.take(31_000));
        assertFalse(budget.take(32_000));
    }

    @Test public void onlyAMinuteOfPlayingGivesTheRetriesBack() {
        budget.ready(0);
        assertTrue(budget.take(10_000));
        assertTrue(budget.take(11_000));
        budget.ready(12_000);
        assertFalse(budget.take(50_000));
        budget.ready(51_000);
        budget.ready(90_000); // a later READY after a rebuffer does not restart the minute
        assertTrue(budget.take(111_000));
    }
}
