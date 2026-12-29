package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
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
    public void aSignalOfACrashIsANativeCrashWithoutARecord() {
        // The 32-bit TV of 2026-12 (3.8.1), 14 times in a day: reason=2 status=11.
        assertEquals("SIGSEGV", PluginDeaths.crashSignal(2, 11));
        assertTrue(PluginDeaths.crashed(2, 11));
        String[] names = {"SIGILL", "SIGTRAP", "SIGABRT", "SIGBUS", "SIGFPE"};
        for (int status = 4; status <= 8; status++) {
            assertEquals(names[status - 4], PluginDeaths.crashSignal(2, status));
            assertTrue(PluginDeaths.crashed(2, status));
        }
        // With a record of the crash (reason=5) the status says nothing, and it is not told as a signal.
        assertTrue(PluginDeaths.crashed(5, 0));
        assertEquals("", PluginDeaths.crashSignal(5, 11));
    }

    @Test
    public void beingKilledOrLeavingWithTheSameNumberIsNoCrash() {
        // SIGKILL and SIGTERM: the system, a cleaner app or the plugin itself, nothing says which.
        assertFalse(PluginDeaths.crashed(2, 9));
        assertFalse(PluginDeaths.crashed(2, 15));
        // exit(11), low memory, a Java crash, not responding, asked for by the user.
        for (int reason : new int[]{0, 1, 3, 4, 6, 10, 11, 13}) assertFalse(PluginDeaths.crashed(reason, 11));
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

    /** For a results page Android brings back: does it search again by itself (RestoredSearch). */
    @Test
    public void theLastProcessCrashedInJavaOrInNativeCode() {
        String front = "at=100000 screen=VideoActivity calls=0 mem=none", away = front + " away=90000";
        for (String trail : new String[]{front, away}) {
            assertTrue(PluginDeaths.crashed(2, 11, 100_100, trail, ""));
            assertTrue(PluginDeaths.crashed(5, 6, 100_100, trail, ""));
            assertTrue(PluginDeaths.crashed(4, 0, 100_100, trail, ""));
            // Ended for want of memory, by SIGKILL, by the user, as not responding, or by an update.
            for (int reason : new int[]{3, 6, 10, 11, 13, 16}) assertFalse(PluginDeaths.crashed(reason, 0, 100_100, trail, ""));
            assertFalse(PluginDeaths.crashed(2, 9, 100_100, trail, ""));
        }
        // The record is an earlier process's: this one's is missing, and the page in front decides.
        assertTrue(PluginDeaths.crashed(3, 0, 50_000, front, ""));
        assertFalse(PluginDeaths.crashed(2, 11, 50_000, away, ""));
        assertTrue(PluginDeaths.crashed(2, 11, 50_000, "", ""));
        // Within a second of the trail, but that process looked at its libraries long after it.
        assertTrue(PluginDeaths.crashed(3, 0, 99_500, front, "at=110000 kernel=x:11 whole"));
        assertFalse(PluginDeaths.crashed(3, 0, 99_500, front, "at=99000 kernel=x:11 whole"));
    }
}
