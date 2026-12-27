package com.fongmi.android.tv.player.engine;

import static com.fongmi.android.tv.player.engine.PlayerEngine.HARD;
import static com.fongmi.android.tv.player.engine.PlayerEngine.SOFT;
import static com.fongmi.android.tv.player.engine.PlayerEngine.Type.EXO;
import static com.fongmi.android.tv.player.engine.PlayerEngine.Type.MPV;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DecodeChoiceTest {

    private boolean setting;
    private final DecodeChoice choice = new DecodeChoice(() -> setting);

    @Test
    public void theButtonWorksWithoutTheSetting() {
        choice.onStart("s@@@a@@@1");
        assertEquals(HARD, choice.of(EXO));
        choice.toggle(EXO);
        assertEquals(SOFT, choice.of(EXO));
        assertTrue(choice.isSoftwarePicked());
        // The next episode, or the address asked again.
        choice.onStart("s@@@a@@@1");
        assertEquals(SOFT, choice.of(EXO));
        choice.toggle(EXO);
        assertEquals(HARD, choice.of(EXO));
        assertFalse(choice.isSoftwarePicked());
    }

    @Test
    public void theSettingSaysHowEveryTitleStarts() {
        setting = true;
        choice.onStart("s@@@a@@@1");
        assertEquals(SOFT, choice.of(EXO));
        assertFalse("not pressed: a slow software decoder may still give way", choice.isSoftwarePicked());
        choice.toggle(EXO);
        assertEquals(HARD, choice.of(EXO));
        choice.onStart("s@@@b@@@1");
        assertEquals("the press was for the title before", SOFT, choice.of(EXO));
        setting = false;
        assertEquals(HARD, choice.of(EXO));
    }

    @Test
    public void amongLiveChannelsThePressHolds() {
        choice.onStart("http://a.example/1.m3u8");
        choice.toggle(EXO);
        choice.onStart("http://a.example/2.m3u8");
        assertEquals(SOFT, choice.of(EXO));
        choice.onStart("s@@@a@@@1");
        assertEquals("and not in a film after them", HARD, choice.of(EXO));
    }

    @Test
    public void aFailedDecoderChangesNothingInExo() {
        choice.onStart("s@@@a@@@1");
        choice.onDecoderFailed(EXO);
        assertEquals("the same again", HARD, choice.of(EXO));
    }

    @Test
    public void mpvKeepsItsOwnChoiceAsBefore() {
        setting = true;
        choice.onStart("s@@@a@@@1");
        assertEquals("视频软解 is a setting of Exo's", HARD, choice.of(MPV));
        choice.onDecoderFailed(MPV);
        choice.onStart("s@@@b@@@1");
        assertEquals("as long as the player lives", SOFT, choice.of(MPV));
        setting = false;
        assertEquals(HARD, choice.of(EXO));
        choice.toggle(EXO);
        choice.toggle(MPV);
        assertEquals(SOFT, choice.of(EXO));
        assertEquals(HARD, choice.of(MPV));
    }
}
