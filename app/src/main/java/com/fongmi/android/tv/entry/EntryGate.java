package com.fongmi.android.tv.entry;

import java.util.function.Predicate;

/**
 * Which Home is the app's one, and what was asked of it from outside.
 * <p>
 * Home starts the local server, the configuration and (TV) casting for the whole app and ends them when it goes, so there may be
 * only one. Android does not see to that. With a page of the app over Home it makes a second one for any intent unlike the one the
 * task began with: a share, a file, a search, the icon of another launcher. From its share window it makes one in a task of its
 * own. And an app that a share had started was only brought to the front by the next share, which never reached it: to
 * Android that is the intent the task began with, as it does not compare what is shared (LDPlayer, 2026-12-22).
 * <p>
 * Used on the main thread.
 */
public final class EntryGate<H, R> {

    public enum Step {
        /** The app's Home: it sets itself up. */
        OPEN,
        /** There is one already: the request is left to that one, and the new one goes. */
        PASS_ON,
        /** None yet, and another app has made this one: it makes way for one made as the icon does it, which gets the request. */
        START_CLEAN
    }

    private final Predicate<H> alive;
    private H home;
    private R asked;

    public EntryGate(Predicate<H> alive) {
        this.alive = alive;
    }

    /** What a Home just created is to do. outside: another app's intent has made it; request: what that asks for, null for nothing. */
    public Step enter(H page, boolean outside, R request) {
        ask(request);
        if (home() != null) return Step.PASS_ON;
        if (outside) return Step.START_CLEAN;
        home = page;
        return Step.OPEN;
    }

    /** Android is ending the Home there is by itself, which that one does not know yet: the next one takes its place. */
    public void giveUp() {
        home = null;
    }

    /** A request that came to the Home there is. The newest counts: one still waiting is replaced. */
    public void ask(R request) {
        if (request != null) asked = request;
    }

    /** What waits, handed out once: a Home that loads again must not open an old film again. */
    public R take() {
        R request = asked;
        asked = null;
        return request;
    }

    /** The app's Home, or null when there is none that is there to stay. */
    public H home() {
        return home != null && alive.test(home) ? home : null;
    }

    /**
     * A Home is destroyed. True when it was the app's and no other has taken over: only then what Home started ends. Android may
     * destroy the old one after the new one has begun (Back and the icon again at once), which left the new one without a server.
     */
    public boolean leave(H page) {
        if (home != page) return false;
        home = null;
        return true;
    }
}
