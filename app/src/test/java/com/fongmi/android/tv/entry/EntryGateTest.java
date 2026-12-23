package com.fongmi.android.tv.entry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.entry.EntryGate.Step;

import org.junit.Test;

public class EntryGateTest {

    private static final class Home {
        private boolean finishing;
    }

    private final EntryGate<Home, String> gate = new EntryGate<>(home -> !home.finishing);

    private Home opened() {
        Home home = new Home();
        assertEquals(Step.OPEN, gate.enter(home, false, null));
        return home;
    }

    @Test
    public void shareOverAPageGoesToTheHomeThereIs() {
        Home first = opened();
        assertEquals(Step.PASS_ON, gate.enter(new Home(), true, "film"));
        assertSame(first, gate.home());
        assertEquals("film", gate.take());
    }

    @Test
    public void appStartedByAShareGetsAHomeAsTheIconMakesIt() {
        Home started = new Home();
        assertEquals(Step.START_CLEAN, gate.enter(started, true, "first"));
        assertNull(gate.home());
        Home clean = opened();
        assertFalse(gate.leave(started));
        assertEquals("first", gate.take());
        assertEquals(Step.PASS_ON, gate.enter(new Home(), true, "second"));
        assertSame(clean, gate.home());
        assertEquals("second", gate.take());
    }

    @Test
    public void appStartedByAShareOfNothingIsMadeCleanToo() {
        // Else the next share would be to Android the intent the task began with, and would not come through.
        assertEquals(Step.START_CLEAN, gate.enter(new Home(), true, null));
        opened();
        assertNull(gate.take());
    }

    @Test
    public void anotherIconOverAPageAsksForNothing() {
        Home first = opened();
        assertEquals(Step.PASS_ON, gate.enter(new Home(), false, null));
        assertSame(first, gate.home());
        assertNull(gate.take());
    }

    @Test
    public void requestIsHandedOutOnce() {
        opened();
        gate.ask("film");
        assertEquals("film", gate.take());
        assertNull(gate.take());
    }

    @Test
    public void newestRequestCountsAndNoRequestReplacesNone() {
        opened();
        gate.ask("old");
        gate.ask("new");
        gate.ask(null);
        assertEquals("new", gate.take());
    }

    @Test
    public void oneTooManyEndsNothingWhenItGoes() {
        Home first = opened(), extra = new Home();
        gate.enter(extra, true, "film");
        assertFalse(gate.leave(extra));
        assertTrue(gate.leave(first));
        assertNull(gate.home());
    }

    @Test
    public void lateEndOfTheOldHomeLeavesTheNewOneAlone() {
        Home old = opened();
        old.finishing = true;
        assertNull(gate.home());
        Home next = opened();
        assertFalse(gate.leave(old));
        assertSame(next, gate.home());
        assertTrue(gate.leave(next));
    }

    @Test
    public void homeWhoseTaskWasClearedIsReplacedAndEndsNothing() {
        // The old one still looks alive: Android ends it, not the app.
        Home old = opened();
        gate.giveUp();
        Home next = opened();
        assertFalse(gate.leave(old));
        assertSame(next, gate.home());
    }

    @Test
    public void shareWhileTheOldHomeIsGoingWaitsForTheNextOne() {
        Home old = opened();
        old.finishing = true;
        assertEquals(Step.START_CLEAN, gate.enter(new Home(), true, "film"));
        assertTrue(gate.leave(old));
        opened();
        assertEquals("film", gate.take());
    }

    @Test
    public void homeMadeAgainAfterItsOwnEndIsTheAppsHome() {
        assertTrue(gate.leave(opened()));
        Home again = opened();
        assertSame(again, gate.home());
        assertNull(gate.take());
    }
}
