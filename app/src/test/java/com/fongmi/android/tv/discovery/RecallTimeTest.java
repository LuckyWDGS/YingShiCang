package com.fongmi.android.tv.discovery;

import org.junit.Test;

import static org.junit.Assert.*;

public class RecallTimeTest {
    @Test public void theTimeRunsFromTheFirstRoundWhateverFollows() {
        RecallTime time = new RecallTime();
        assertTrue(time.start(1000));
        // A second round after six seconds without cards, and a retry after that.
        assertFalse(time.start(7000));
        assertEquals(6000, time.spent(7000));
        assertEquals(2000, time.left(7000));
        assertFalse(time.start(8500));
        assertEquals(1, time.left(8999));
        assertEquals(0, time.left(9000));
        assertEquals(0, time.left(13000));
    }

    @Test public void anotherLookHasItsOwnTime() {
        RecallTime time = new RecallTime();
        assertFalse(time.running());
        assertEquals(0, time.spent(5000));
        assertEquals(RecallTime.LIMIT_MS, time.left(5000));
        time.start(0);
        assertTrue(time.running());
        time.stop();
        assertFalse(time.running());
        assertTrue(time.start(20000));
        assertEquals(RecallTime.LIMIT_MS, time.left(20000));
    }
}
