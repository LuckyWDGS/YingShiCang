package com.fongmi.android.tv.dlna;

/**
 * In-place retries of what a phone cast to the TV, as the detail page has them for a line: two in a
 * row, given back by a minute of playing, and none for an address that never played.
 */
public final class CastRetryBudget {

    private static final int RETRIES = 2;
    private static final long REFILL_MS = 60_000;

    private boolean played;
    private int used;
    // First READY since the last failure, -1 until then.
    private long readyAt = -1;

    /** Something else was cast. */
    public void reset() {
        played = false;
        used = 0;
        readyAt = -1;
    }

    public void ready(long now) {
        played = true;
        if (readyAt < 0) readyAt = now;
    }

    /** Whether this failure may be answered by a retry; counts it when it may. */
    public boolean take(long now) {
        if (readyAt >= 0 && now - readyAt >= REFILL_MS) used = 0;
        readyAt = -1;
        if (!played || used >= RETRIES) return false;
        used++;
        return true;
    }
}
