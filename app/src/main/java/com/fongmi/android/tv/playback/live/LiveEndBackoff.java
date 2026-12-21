package com.fongmi.android.tv.playback.live;

/**
 * What the live page does when its stream ends. A stream that ended before it ever played, or less than
 * {@link #QUICK_MS} after it started playing, is opened again after a growing pause (1s, 2s, 4s); after
 * {@link #RETRIES} such ends in a row it is not opened again and the page reports a playback error instead.
 * A stream that played longer is opened again at once, as before. (2026-12-20: an rtsp:// channel that ended
 * 50ms after every start was reopened about five times a second, without end.)
 */
final class LiveEndBackoff {

    static final long QUICK_MS = 10_000;
    static final int RETRIES = 3;
    static final long FIRST_PAUSE_MS = 1_000;
    /** {@link #ended(long)}'s answer when the stream is not to be opened again. */
    static final long GIVE_UP = -1;

    // Start of the stream in hand and its first READY, -1 until then.
    private long startedAt = -1;
    private long readyAt = -1;
    private int quickEnds;

    /** A stream of the same channel line was started: a new attempt, its ends still counted. */
    void started(long now) {
        startedAt = now;
        readyAt = -1;
    }

    void ready(long now) {
        if (startedAt >= 0 && readyAt < 0) readyAt = now;
    }

    /** Another channel or line: its ends are counted from nothing. */
    void reset() {
        quickEnds = 0;
        startedAt = -1;
        readyAt = -1;
    }

    /** The stream ended: the pause before opening it again, 0 for at once, or {@link #GIVE_UP}. */
    long ended(long now) {
        boolean quick = readyAt < 0 || now - readyAt < QUICK_MS;
        startedAt = -1;
        readyAt = -1;
        if (!quick) {
            quickEnds = 0;
            return 0;
        }
        if (++quickEnds <= RETRIES) return FIRST_PAUSE_MS << (quickEnds - 1);
        // Given up: whatever opens the stream next (the user, another line) has the retries again.
        quickEnds = 0;
        return GIVE_UP;
    }

    /** Quick ends in a row so far (0 again once given up). */
    int quickEnds() {
        return quickEnds;
    }
}
