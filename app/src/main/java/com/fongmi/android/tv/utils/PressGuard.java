package com.fongmi.android.tv.utils;

import java.util.HashSet;
import java.util.Set;

/**
 * Drops a second press of the key that has just opened or closed something. Some remotes send one press twice, and
 * a TV sent a held OK as presses of its own (55 in 30s, 2026-11-23). The filter panel takes the focus as it opens
 * and gives it back as it closes, so the second press landed on the option just focused and closed the panel
 * again, or on a card and opened a film. Only the same key is dropped, the whole press with its release; each
 * dropped press starts the time again; any other key in between ends it, for the next press: one already being
 * dropped is dropped to its end (MENU acts on its release alone). So is a release without a press of its own since
 * then: two presses that overlap. Pure Java: the caller hands over the event's own times.
 */
public final class PressGuard {
    static final long MS = 400;
    private static final int NONE = 0; // KEYCODE_UNKNOWN
    private int key = NONE;
    private long last, ms;
    // The keys whose press is being dropped, until their release: the other key may arm it anew in between.
    private final Set<Integer> dropping = new HashSet<>();

    /** key has just done its work, with the event of this time. */
    public void arm(int key, long time) {
        arm(key, time, MS);
    }

    public void arm(int key, long time, long ms) {
        this.key = key;
        this.ms = ms;
        last = time;
        dropping.remove(key);
    }

    /** True when this event is part of a press to leave out. */
    public boolean drops(int key, boolean down, int repeat, long time) {
        // A key the system could not name is no key in between: a Sony BRAVIA sends them all the time.
        if (key == NONE) return false;
        if (down && repeat == 0) {
            if (key == this.key && time - last < ms) dropping.add(key);
            else {
                this.key = NONE;
                dropping.remove(key);
            }
        }
        if (!dropping.contains(key)) return !down && key == this.key;
        // A shorter time is meant for one press sent twice, and is not made longer by it.
        if (key == this.key && ms == MS) last = time;
        if (!down) dropping.remove(key);
        return true;
    }
}
