package com.fongmi.android.tv.playback.live;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LiveEndBackoffTest {

    // The rtsp:// channel of 2026-12-20: BUFFERING, then ENDED 50-200ms later, never READY.
    @Test public void aStreamEndingBeforeItPlaysIsReopenedAfterGrowingPausesThenGivenUp() {
        LiveEndBackoff backoff = new LiveEndBackoff();
        long now = 0;
        long[] expected = {1_000, 2_000, 4_000, LiveEndBackoff.GIVE_UP};
        for (long pause : expected) {
            backoff.started(now);
            now += 50;
            assertEquals(pause, backoff.ended(now));
            now += Math.max(pause, 0);
        }
    }

    @Test public void endingSoonAfterReadyCountsAsQuick() {
        LiveEndBackoff backoff = new LiveEndBackoff();
        backoff.started(0);
        backoff.ready(1_500);
        assertEquals(1_000, backoff.ended(1_550));
        backoff.started(3_000);
        backoff.ready(4_000);
        assertEquals(2_000, backoff.ended(4_000 + LiveEndBackoff.QUICK_MS - 1));
    }

    @Test public void aStreamThatPlayedIsReopenedAtOnceAndClearsTheCount() {
        LiveEndBackoff backoff = new LiveEndBackoff();
        backoff.started(0);
        assertEquals(1_000, backoff.ended(100));
        backoff.started(1_100);
        assertEquals(2_000, backoff.ended(1_200));
        backoff.started(3_200);
        backoff.ready(4_000);
        assertEquals(0, backoff.ended(4_000 + LiveEndBackoff.QUICK_MS));
        assertEquals(0, backoff.quickEnds());
        backoff.started(20_000);
        assertEquals(1_000, backoff.ended(20_100));
    }

    @Test public void aLaterReadyAfterARebufferDoesNotRestartTheClock() {
        LiveEndBackoff backoff = new LiveEndBackoff();
        backoff.started(0);
        backoff.ready(1_000);
        backoff.ready(30_000);
        assertEquals(0, backoff.ended(30_100));
    }

    @Test public void anotherChannelOrLineStartsWithFullRetries() {
        LiveEndBackoff backoff = new LiveEndBackoff();
        for (int i = 0; i < LiveEndBackoff.RETRIES; i++) {
            backoff.started(i * 10_000L);
            backoff.ended(i * 10_000L + 50);
        }
        backoff.reset();
        backoff.started(100_000);
        assertEquals(1_000, backoff.ended(100_050));
    }

    @Test public void afterGivingUpTheNextOpeningHasTheRetriesAgain() {
        LiveEndBackoff backoff = new LiveEndBackoff();
        for (int i = 0; i < LiveEndBackoff.RETRIES; i++) {
            backoff.started(i * 10_000L);
            backoff.ended(i * 10_000L + 50);
        }
        backoff.started(50_000);
        assertEquals(LiveEndBackoff.GIVE_UP, backoff.ended(50_050));
        backoff.started(60_000);
        assertEquals(1_000, backoff.ended(60_050));
    }

    @Test public void aReadyBeforeAnyStartIsIgnored() {
        LiveEndBackoff backoff = new LiveEndBackoff();
        backoff.ready(0);
        backoff.started(100_000);
        assertEquals(1_000, backoff.ended(100_050));
    }
}
