package com.fongmi.android.tv.api.loader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GoneScriptsTest {

    private static final String SCRIPT = "https://scripts.test/a.js";

    private long now = 1_000_000;
    private String saved = "";
    private int writes;

    private GoneScripts launch() {
        return new GoneScripts(() -> now, saved, value -> {
            saved = value;
            writes++;
        });
    }

    @Test
    public void aScriptThatIsGoneIsPassedOverForSixHoursAcrossLaunches() {
        GoneScripts first = launch();
        assertFalse(first.known(SCRIPT));
        first.refused(SCRIPT, 404);
        first.refused("https://scripts.test/b.js", 410);
        assertTrue(first.known(SCRIPT));
        assertFalse(first.known("https://scripts.test/c.js"));
        // The address itself is not written down.
        assertFalse(saved.contains("scripts.test"));
        now += GoneScripts.KEEP_MS - 1;
        GoneScripts next = launch();
        assertTrue(next.known(SCRIPT));
        assertTrue(next.known("https://scripts.test/b.js"));
        now++;
        assertFalse(next.known(SCRIPT));
        // Still gone: another six hours from now.
        next.refused(SCRIPT, 404);
        assertTrue(next.known(SCRIPT));
    }

    /** A limit or a block may pass within minutes: SourceBench rests those sources. */
    @Test
    public void otherRefusalsAreAskedAgain() {
        GoneScripts gone = launch();
        for (int status : new int[]{400, 401, 403, 421, 451}) gone.refused(SCRIPT, status);
        assertFalse(gone.known(SCRIPT));
        assertEquals(0, writes);
    }

    @Test
    public void aScriptThatLoadsOrAReloadByTheUserEndsIt() {
        GoneScripts gone = launch();
        gone.refused(SCRIPT, 404);
        gone.refused("https://scripts.test/b.js", 404);
        gone.loaded(SCRIPT);
        assertFalse(gone.known(SCRIPT));
        assertTrue(launch().known("https://scripts.test/b.js"));
        gone.clear();
        assertFalse(gone.known("https://scripts.test/b.js"));
        assertFalse(launch().known("https://scripts.test/b.js"));
    }

    /** A search starts hundreds of sources: only a change is written. */
    @Test
    public void onlyChangesAreWritten() {
        GoneScripts gone = launch();
        gone.loaded(SCRIPT);
        gone.clear();
        assertEquals(0, writes);
        gone.refused(SCRIPT, 404);
        gone.refused(SCRIPT, 404);
        assertEquals(1, writes);
        gone.loaded("https://scripts.test/b.js");
        assertEquals(1, writes);
    }
}
