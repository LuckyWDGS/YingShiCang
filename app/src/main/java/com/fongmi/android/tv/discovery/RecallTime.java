package com.fongmi.android.tv.discovery;

/**
 * How long the tabs look for cards under the choices kept from the last time before everything is shown. It is one time for
 * the whole look: a round without cards is followed by another or by its retry, and none of them starts it again.
 */
public final class RecallTime {
    static final long LIMIT_MS = 8000;
    private long start = -1;

    /** A round of the look begins. True for the first one, from which the time runs. */
    public boolean start(long now) {
        if (running()) return false;
        start = now;
        return true;
    }

    public void stop() {
        start = -1;
    }

    public boolean running() {
        return start >= 0;
    }

    public long spent(long now) {
        return running() ? now - start : 0;
    }

    public long left(long now) {
        return Math.max(0, LIMIT_MS - spent(now));
    }
}
