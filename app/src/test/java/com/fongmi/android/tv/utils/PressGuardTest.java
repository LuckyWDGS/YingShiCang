package com.fongmi.android.tv.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PressGuardTest {
    private static final int OK = 23, MENU = 82, DOWN = 20, BACK = 4, UNKNOWN = 0;
    private final PressGuard guard = new PressGuard();

    private boolean down(int key, long time) { return guard.drops(key, true, 0, time); }
    private boolean up(int key, long time) { return guard.drops(key, false, 0, time); }

    @Test
    public void nothingIsDroppedUntilAKeyHasDoneItsWork() {
        assertFalse(down(OK, 0));
        assertFalse(up(OK, 60));
        assertFalse(down(OK, 100));
        assertFalse(up(OK, 160));
    }

    @Test
    public void theSecondHalfOfADoublePressIsDroppedWhole() {
        guard.arm(OK, 1000);
        assertTrue(down(OK, 1120));
        assertTrue(guard.drops(OK, true, 1, 1150));
        assertTrue(up(OK, 1180));
        // Each dropped press starts the time again: a held OK that arrives as many presses does nothing further.
        for (long time = 1500; time < 5000; time += 300) {
            assertTrue(down(OK, time));
            assertTrue(up(OK, time + 50));
        }
    }

    @Test
    public void aPressAfterThePauseCounts() {
        guard.arm(OK, 1000);
        assertFalse(down(OK, 1400));
        assertFalse(up(OK, 1450));
        assertFalse(down(OK, 1500));
    }

    @Test
    public void onlyTheSameKeyAndNothingInBetween() {
        guard.arm(OK, 1000);
        assertFalse(down(MENU, 1050));
        assertFalse(up(MENU, 1080));
        // OK, 菜单, OK: the last OK is meant.
        assertFalse(down(OK, 1100));

        guard.arm(OK, 2000);
        for (int key : new int[]{DOWN, BACK}) {
            assertFalse(down(key, 2050));
            assertFalse(up(key, 2080));
        }
        assertFalse(down(OK, 2100));

        guard.arm(MENU, 3000);
        assertTrue(down(MENU, 3100));
        assertTrue(up(MENU, 3150));
    }

    /** MENU acts on its release alone: let through, it closed the panel that its own first press had just opened. */
    @Test
    public void aKeyInBetweenDoesNotLetTheReleaseOfADroppedPressThrough() {
        guard.arm(MENU, 1000);
        assertTrue(down(MENU, 1100));
        assertFalse(down(DOWN, 1150));
        assertFalse(up(DOWN, 1180));
        assertTrue(guard.drops(MENU, true, 1, 1190));
        assertTrue(up(MENU, 1200));
        // The key in between ended it: the next press is meant, down and up.
        assertFalse(down(MENU, 1250));
        assertFalse(up(MENU, 1300));

        // Its release never came: the next press of it is a new one, whatever was being dropped.
        guard.arm(MENU, 2000);
        assertTrue(down(MENU, 2100));
        assertFalse(down(DOWN, 2150));
        assertFalse(down(MENU, 2200));
        assertFalse(up(MENU, 2250));
    }

    /** MENU opened the panel and its second half is still down when OK closes it: its release must not open it again. */
    @Test
    public void theOtherKeyDoingItsWorkDoesNotLetTheReleaseThroughEither() {
        guard.arm(MENU, 1000);
        assertTrue(down(MENU, 1100));
        assertFalse(down(OK, 1150));
        assertFalse(up(OK, 1180));
        guard.arm(OK, 1180);
        assertTrue(up(MENU, 1220));
        // The time of OK runs from OK alone.
        assertFalse(down(OK, 1590));
        assertFalse(up(OK, 1620));

        guard.arm(MENU, 2000);
        assertTrue(down(MENU, 2100));
        guard.arm(OK, 2150);
        assertTrue(down(OK, 2200));
        assertTrue(up(MENU, 2230));
        assertTrue(up(OK, 2250));
    }

    @Test
    public void aKeyWithoutANameIsNoKeyInBetween() {
        guard.arm(OK, 1000);
        assertFalse(down(UNKNOWN, 1050));
        assertFalse(up(UNKNOWN, 1060));
        assertTrue(down(OK, 1100));
        assertTrue(up(OK, 1150));
    }

    @Test
    public void theReleaseThatArmedItIsNotItsOwnVictim() {
        // The panel opens on the release of OK; a late repeat of another key held meanwhile is let through.
        assertFalse(down(OK, 900));
        assertFalse(up(OK, 1000));
        guard.arm(OK, 1000);
        assertFalse(guard.drops(DOWN, true, 3, 1010));
        assertFalse(up(DOWN, 1020));
    }

    /** Opening the history: a remote that sends one press twice is caught, a quick second press is meant. */
    @Test
    public void aShorterGuardLetsAQuickPressThrough() {
        guard.arm(OK, 1000, 200);
        assertTrue(down(OK, 1120));
        assertTrue(up(OK, 1150));
        assertFalse(down(OK, 1260));
        assertFalse(up(OK, 1300));
        guard.arm(OK, 2000);
        assertTrue("elsewhere as before", down(OK, 2300));
    }

    /** Down, down, up, up: the second release has no press of its own since the first one opened the panel. */
    @Test
    public void ofTwoPressesThatOverlapTheSecondIsDropped() {
        assertFalse(down(MENU, 900));
        assertFalse(down(MENU, 930));
        assertFalse(up(MENU, 1000));
        guard.arm(MENU, 1000);
        assertTrue(up(MENU, 1030));
        // The next one is whole again.
        assertFalse(down(MENU, 1500));
        assertFalse(up(MENU, 1550));
    }
}
