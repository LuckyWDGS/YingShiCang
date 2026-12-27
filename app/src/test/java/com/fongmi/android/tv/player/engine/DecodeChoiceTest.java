package com.fongmi.android.tv.player.engine;

import static com.fongmi.android.tv.player.engine.PlayerEngine.HARD;
import static com.fongmi.android.tv.player.engine.PlayerEngine.SOFT;
import static com.fongmi.android.tv.player.engine.PlayerEngine.Type.EXO;
import static com.fongmi.android.tv.player.engine.PlayerEngine.Type.MPV;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DecodeChoiceTest {

    private boolean setting;
    private String key;
    private final DecodeChoice choice = new DecodeChoice(() -> setting);

    @Test
    public void theButtonWorksWithoutTheSetting() {
        choice.onStart(key = "s@@@a@@@1");
        assertEquals(HARD, choice.of(EXO));
        choice.toggle(EXO, key);
        assertEquals(SOFT, choice.of(EXO));
        // The next episode, or the address asked again.
        choice.onStart(key = "s@@@a@@@1");
        assertEquals(SOFT, choice.of(EXO));
        choice.toggle(EXO, key);
        assertEquals(HARD, choice.of(EXO));
    }

    @Test
    public void theSettingSaysHowEveryTitleStarts() {
        setting = true;
        choice.onStart(key = "s@@@a@@@1");
        assertEquals(SOFT, choice.of(EXO));
        choice.toggle(EXO, key);
        assertEquals(HARD, choice.of(EXO));
        choice.onStart(key = "s@@@b@@@1");
        assertEquals("the press was for the title before", SOFT, choice.of(EXO));
        setting = false;
        assertEquals(HARD, choice.of(EXO));
    }

    /** On a page whose film has no address yet. */
    @Test
    public void theButtonSaysWhatTheFilmWillStartWith() {
        setting = true;
        assertEquals(SOFT, choice.of(EXO, "s@@@a@@@1"));
        choice.onStart(key = "s@@@a@@@1");
        choice.toggle(EXO, key);
        assertEquals(HARD, choice.of(EXO, key));
        assertEquals("the press was for the title before", SOFT, choice.of(EXO, "s@@@b@@@1"));
        choice.toggle(EXO, "s@@@b@@@1");
        assertEquals("the press changes what the button says", HARD, choice.of(EXO, "s@@@b@@@1"));
        assertEquals("a live channel without an address", SOFT, choice.of(EXO, null));
        assertEquals("MPV has its own", HARD, choice.of(MPV, "s@@@c@@@1"));
    }

    @Test
    public void amongLiveChannelsThePressHolds() {
        choice.onStart(key = "http://a.example/1.m3u8");
        choice.toggle(EXO, key);
        choice.onStart(key = "http://a.example/2.m3u8");
        assertEquals(SOFT, choice.of(EXO));
        choice.onStart(key = "s@@@a@@@1");
        assertEquals("and not in a film after them", HARD, choice.of(EXO));
    }

    @Test
    public void aFailedDecoderChangesNothingInExo() {
        choice.onStart(key = "s@@@a@@@1");
        choice.onDecoderFailed(EXO);
        assertEquals("the same again", HARD, choice.of(EXO));
    }

    @Test
    public void mpvKeepsItsOwnChoiceAsBefore() {
        setting = true;
        choice.onStart(key = "s@@@a@@@1");
        assertEquals("视频软解 is a setting of Exo's", HARD, choice.of(MPV));
        choice.onDecoderFailed(MPV);
        choice.onStart(key = "s@@@b@@@1");
        assertEquals("as long as the player lives", SOFT, choice.of(MPV));
        setting = false;
        assertEquals(HARD, choice.of(EXO));
        choice.toggle(EXO, key);
        choice.toggle(MPV, key);
        assertEquals(SOFT, choice.of(EXO));
        assertEquals(HARD, choice.of(MPV));
    }

    /** Another source of the title, its next season, or another id from the same source. */
    @Test
    public void thePressStaysWithTheTitleUnderAnotherKey() {
        choice.onStart(key = "a@@@1@@@1");
        choice.toggle(EXO, key);
        choice.follow("a@@@1@@@1", "b@@@7@@@1");
        choice.onStart("b@@@7@@@1");
        assertEquals(SOFT, choice.of(EXO));
        choice.follow("x@@@1@@@1", "c@@@1@@@1");
        choice.onStart("c@@@1@@@1");
        assertEquals("of another title it is not", HARD, choice.of(EXO));
    }

    /** Full screen, the button, and the address is still being fetched. */
    @Test
    public void aPressBeforeTheFilmStartsIsForThatFilm() {
        choice.onStart("s@@@before@@@1");
        choice.toggle(EXO, "s@@@a@@@1");
        assertEquals(SOFT, choice.of(EXO));
        choice.onStart("s@@@a@@@1");
        assertEquals(SOFT, choice.of(EXO));
    }
}
