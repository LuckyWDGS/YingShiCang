package com.fongmi.android.tv.search;

import java.util.function.BooleanSupplier;

/**
 * Whether a results page Android brings back searches again by itself. After a crash it does not (user 2026-12-28): the
 * page came back below a player page that had gone down, asked every source anew and in four of ten cases ended the app
 * once more. Brought back otherwise (the app was ended in the background, or the page alone was made anew) it does, as
 * before.
 */
public final class RestoredSearch {

    private RestoredSearch() {
    }

    /**
     * @param run     the process that left the page's state; null when nothing was left, or by a version that did not say
     * @param now     this process
     * @param waiting the page was already waiting for the user when it was left
     * @param crashed how the process before this one ended; asked only when it matters
     */
    public static boolean waits(String run, String now, boolean waiting, BooleanSupplier crashed) {
        return waiting || run != null && !run.equals(now) && crashed.getAsBoolean();
    }
}
