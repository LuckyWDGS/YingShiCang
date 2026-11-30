package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PluginDeathsTest {

    @Test
    public void aNativeCrashRecordedRightAfterTheTrailIsThatProcesssEnd() {
        assertTrue(PluginDeaths.ended(true, 100_000, 100_140));
        assertTrue(PluginDeaths.ended(true, 100_000, 100_000 + PluginDeaths.SAME_DEATH_MS));
        // The two clocks are read a moment apart.
        assertTrue(PluginDeaths.ended(true, 100_000, 99_600));
    }

    @Test
    public void anyOtherEndingOrAnotherProcesssRecordConcludesNothing() {
        // Closed by the user, or by the system for memory, while a class happened to be made.
        assertFalse(PluginDeaths.ended(false, 100_000, 100_140));
        // An old record: the process that left the trail ended without one.
        assertFalse(PluginDeaths.ended(true, 100_000, 40_000));
        assertFalse(PluginDeaths.ended(true, 100_000, 100_001 + PluginDeaths.SAME_DEATH_MS));
        assertFalse(PluginDeaths.ended(true, -1, 100_000));
    }
}
