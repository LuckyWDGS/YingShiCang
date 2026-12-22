package com.fongmi.android.tv.dlna;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class CastSeekTest {

    private static final String FILM = "http://192.168.1.5:8080/a.mp4";
    private static final String NEXT = "http://192.168.1.5:8080/b.mp4";

    private final CastSeek seek = new CastSeek();
    private final Player player = new Player();

    /** Seek before the page has started the film: it is opened there, and no seek follows. */
    @Test public void aPlaceNamedBeforeTheStartIsWhereTheFilmBegins() {
        seek.film(FILM);
        seek.ask(60_000);
        assertEquals(60_000, seek.take(FILM));
        player.playing = FILM;
        assertFalse(player.changed());
        assertEquals(-1, seek.take(FILM)); // started once more: from where it was, not from there again
    }

    /** Seek right after Play. MPV's player forgets one that comes before the file is loaded. */
    @Test public void aPlaceNamedWhileTheFilmLoadsIsGoneToOnceItIsLoaded() {
        start(FILM);
        player.ready = false;
        seek.ask(60_000);
        assertFalse(player.changed());
        assertFalse(player.changed());
        player.ready = true;
        assertTrue(player.changed());
        assertFalse(player.changed());
        assertEquals(List.of(60_000L), player.seeks);
    }

    /** Exo is ready while it still loads, and both are while the film plays. */
    @Test public void aFilmThatIsReadyGoesThereAtOnce() {
        start(FILM);
        seek.ask(60_000);
        assertTrue(player.changed());
        seek.ask(0);
        assertTrue(player.changed());
        assertEquals(List.of(60_000L, 0L), player.seeks);
    }

    /** A finger on the phone's time bar names many. */
    @Test public void theLastPlaceNamedCounts() {
        start(FILM);
        player.ready = false;
        for (long ms = 10_000; ms <= 90_000; ms += 10_000) seek.ask(ms);
        player.ready = true;
        player.changed();
        assertEquals(List.of(90_000L), player.seeks);
    }

    @Test public void aPlaceIsNotKeptForTheNextFilm() {
        start(FILM);
        player.ready = false;
        seek.ask(60_000);
        seek.film(NEXT);
        assertEquals(-1, seek.take(NEXT));
        player.playing = NEXT;
        player.ready = true;
        assertFalse(player.changed());
    }

    /** Between the command and the page's start the player still has the film before, or one from the detail page. */
    @Test public void aFilmItIsNotMeantForDoesNotGetIt() {
        start(FILM);
        seek.film(NEXT);
        seek.ask(60_000);
        assertFalse(player.changed());
        assertEquals(-1, seek.take(FILM)); // two casts in a row: the page starts the first one, late
        assertEquals(60_000, seek.take(NEXT));
        assertEquals(List.of(), player.seeks);
    }

    @Test public void aStoppedFilmForgetsIt() {
        start(FILM);
        player.ready = false;
        seek.ask(60_000);
        seek.forget();
        player.ready = true;
        assertFalse(player.changed());
        seek.ask(30_000); // and one named after that is for the next Play
        assertEquals(30_000, seek.take(FILM));
    }

    /** The page of the film before closes, and takes the address with it, just after the next one was cast. */
    @Test public void withoutAnAddressAnyFilmGetsIt() {
        seek.film(FILM);
        seek.film("");
        seek.ask(60_000);
        assertEquals(60_000, seek.take(FILM));
        player.playing = FILM;
        seek.ask(90_000);
        assertTrue(player.changed());
        assertEquals(List.of(90_000L), player.seeks);
    }

    private void start(String address) {
        seek.film(address);
        assertEquals(-1, seek.take(address));
        player.playing = address;
    }

    private class Player {

        private final List<Long> seeks = new ArrayList<>();
        private boolean ready = true;
        private String playing;

        /** What the renderer does whenever the player reports something. */
        private boolean changed() {
            return seek.go(playing, () -> ready, seeks::add);
        }
    }
}
