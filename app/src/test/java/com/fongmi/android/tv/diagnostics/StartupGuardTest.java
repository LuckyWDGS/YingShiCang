package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StartupGuardTest {

    /** What the next process reads: the state as the last one left it, then its own start. */
    private static StartupGuard.State next(StartupGuard.State last) {
        StartupGuard.State state = StartupGuard.State.parse(last.encode());
        state.started();
        return state;
    }

    @Test public void twoLaunchesThatDieWhileLoadingPauseTheThird() {
        StartupGuard.State state = next(new StartupGuard.State());
        assertFalse(state.paused());
        state.loading(true);
        // The plugin kills the process a second later: nothing below runs.
        state = next(state);
        assertEquals(1, state.deaths);
        assertFalse(state.paused());
        state.loading(true);
        state = next(state);
        assertTrue(state.paused());
        // Paused launches load nothing, so they neither count nor clear: it stays paused.
        state = next(state);
        assertTrue(state.paused());
        assertEquals(2, state.deaths);
    }

    @Test public void anEndingAskedForIsNotACrash() {
        // Xiaomi TV 2026-11-28: closed at the user's request five seconds after a load, twice, and loading was paused.
        StartupGuard.State state = new StartupGuard.State();
        state.loading(true);
        state = StartupGuard.State.parse(state.encode());
        state.started(true);
        assertEquals(0, state.deaths);
        assertFalse(state.armed);
        state.loading(true);
        state = StartupGuard.State.parse(state.encode());
        state.started(true);
        assertFalse(state.paused());
        // A crash after it still counts from where the count stood.
        state.loading(true);
        state = next(state);
        assertEquals(1, state.deaths);
    }

    @Test public void onlyADecisionRecordedAfterTheGuardWasArmedIsOnPurpose() {
        long armed = 1_000_000;
        // Closed at the user's request, stopped, a permission taken away, the package replaced.
        for (int reason : new int[]{8, 10, 11, 15, 16}) assertTrue(StartupGuard.onPurpose(reason, armed + 4_000, armed));
        // The two clocks are read a moment apart.
        assertTrue(StartupGuard.onPurpose(10, armed - 500, armed));
        // Crashes, signals, memory, an ANR, or a reason not known here.
        for (int reason : new int[]{0, 1, 2, 3, 4, 5, 6, 7, 9, 12, 13, 14, 17}) assertFalse(StartupGuard.onPurpose(reason, armed + 4_000, armed));
        // An older record is another process's: this one ended without leaving any.
        assertFalse(StartupGuard.onPurpose(10, armed - 60_000, armed));
        assertFalse(StartupGuard.onPurpose(10, armed + 4_000, 0));
    }

    @Test public void aLoadAskedForWhilePausedIsOneTry() {
        StartupGuard.State state = StartupGuard.State.parse("2 0");
        assertTrue(state.paused());
        assertFalse(state.retryFailed());
        state.loading(false);
        assertFalse(state.paused());
        // It dies again: the very next launch is paused, without another automatic load dying first.
        state = next(state);
        assertTrue(state.paused());
        assertTrue(state.retryFailed());
        // And stays so over the launches that load nothing.
        state = next(state);
        assertTrue(state.retryFailed());
        // Asked again, it is one try again.
        state.loading(false);
        assertFalse(state.paused());
        assertTrue(next(state).retryFailed());
    }

    @Test public void aTryThatSurvivesClearsEverything() {
        StartupGuard.State state = StartupGuard.State.parse("2 0");
        state.loading(false);
        state.stable();
        assertEquals("0 0", state.encode());
        assertFalse(next(state).paused());
    }

    @Test public void aTryThatOnlyFailedToLoadIsNotHeldAsARetry() {
        // No network during the try: the count stays one short, but the next pause is an ordinary one.
        StartupGuard.State state = StartupGuard.State.parse("2 0");
        state.loading(false);
        state.disarm();
        state = next(state);
        assertFalse(state.paused());
        state.loading(true);
        state = next(state);
        assertTrue(state.paused());
        assertFalse(state.retryFailed());
    }

    @Test public void aLoadAskedForWhenNotPausedStartsTheCountAgain() {
        StartupGuard.State state = StartupGuard.State.parse("1 0");
        state.loading(false);
        state = next(state);
        assertEquals(1, state.deaths);
        assertFalse(state.paused());
        state.loading(true);
        state = next(state);
        assertTrue(state.paused());
        assertFalse(state.retryFailed());
    }

    @Test public void survivingFailingOrLeavingIsNotACrash() {
        StartupGuard.State state = StartupGuard.State.parse("1 0");
        state.loading(true);
        state.stable();
        assertEquals("0 0", state.encode());
        // An ordinary load failure (no network) and going to the background keep the count but do not add to it.
        state = StartupGuard.State.parse("1 0");
        state.loading(true);
        state.disarm();
        assertEquals(1, next(state).deaths);
        // A normal exit long after start-up.
        state = new StartupGuard.State();
        state.loading(true);
        state.stable();
        assertEquals(0, next(state).deaths);
    }

    @Test public void aDamagedFileStartsClean() {
        for (String text : new String[]{null, "", "x", "1", "a b", "3 1 9", "1 1 0", "1 1 1 1"}) assertEquals("0 0", StartupGuard.State.parse(text).encode());
        assertEquals("1 1 1", StartupGuard.State.parse("1 1 1").encode());
        assertEquals("99 1", StartupGuard.State.parse("5000 1").encode());
        assertEquals("0 0", StartupGuard.State.parse("-4 0").encode());
    }
}
