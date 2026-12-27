package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A new ConfigTrace on the same file is a new process. */
public class ConfigTraceTest {

    private static final String ADDRESS = "https://example.com/tv.json", OTHER = "https://example.org/box.json";
    private static final String CFG = "0123456789abcdef", CHILD = "fedcba9876543210";
    private final List<String> lines = new ArrayList<>();
    private File file;

    @Before
    public void directory() throws Exception {
        file = new File(Files.createTempDirectory("trace-test").toFile(), "trace");
    }

    private ConfigTrace process() {
        lines.clear();
        return new ConfigTrace(file, (event, detail) -> lines.add(event + " " + detail));
    }

    /** The plugin package ended the process: no config_load line was written, and the next launch says which it was. */
    @Test
    public void aLoadThatEndedWithTheProcessIsSaidByTheNextOne() {
        ConfigTrace first = process();
        first.started(ADDRESS, false);
        assertEquals(List.of("config_load_started cfg=unknown by=user"), lines);
        first.known(CFG);
        ConfigTrace second = process();
        assertEquals(List.of("config_load_cut cfg=" + CFG + " step=plugin"), lines);
        assertEquals(Map.of("before", "cut cfg=" + CFG + " step=plugin"), second.describe());
        // Loading is paused, so this launch loads nothing; the next says nothing again, and still knows.
        ConfigTrace third = process();
        assertEquals(List.of(), lines);
        assertEquals(Map.of("before", "cut cfg=" + CFG + " step=plugin"), third.describe());
        third.started(ADDRESS, true);
        assertEquals(List.of("config_load_started cfg=" + CFG + " by=app"), lines);
        assertEquals("loading cfg=" + CFG + " step=fetch", third.describe().get("load"));
    }

    @Test
    public void aLoadThatWentWellIsNotACut() {
        ConfigTrace first = process();
        first.started(ADDRESS, true);
        first.known(CFG);
        first.ended("ok", "from=saved");
        assertEquals("ok cfg=" + CFG + " from=saved", first.describe().get("load"));
        assertFalse(first.describe().containsKey("before"));
        ConfigTrace second = process();
        assertEquals(List.of(), lines);
        assertEquals("ok cfg=" + CFG + " from=saved", second.describe().get("before"));
        // Another address has another mark, not this one's.
        second.started(OTHER, false);
        assertEquals(List.of("config_load_started cfg=unknown by=user"), lines);
    }

    @Test
    public void aFailureKeepsItsKindAndTheMarkKnownBefore() {
        ConfigTrace trace = process();
        trace.started(ADDRESS, true);
        trace.known(CFG);
        trace.ended("ok", "from=network");
        trace.started(ADDRESS, false);
        trace.ended("failed", "kind=http_404 stage=fetch");
        assertEquals("failed cfg=" + CFG + " kind=http_404 stage=fetch", trace.describe().get("load"));
        assertEquals("failed cfg=" + CFG + " kind=http_404 stage=fetch", process().describe().get("before"));
    }

    /** The user picked another line: the load it replaced comes to its end while the new one runs. */
    @Test
    public void aReplacedLoadHasNoSay() throws Exception {
        ConfigTrace trace = process();
        trace.started(ADDRESS, true);
        Thread next = new Thread(() -> {
            trace.started(OTHER, false);
            trace.known(CHILD);
        });
        next.start();
        next.join();
        trace.known(CFG);
        trace.ended("failed", "kind=other stage=jar");
        assertEquals("loading cfg=" + CHILD + " step=plugin", trace.describe().get("load"));
        process();
        assertEquals(List.of("config_load_cut cfg=" + CHILD + " step=plugin"), lines);
    }

    @Test
    public void aCatalogsLineIsWhatIsRemembered() {
        ConfigTrace trace = process();
        trace.started(ADDRESS, false);
        trace.started(OTHER, false);
        trace.known(CHILD);
        trace.ended("ok", "from=network");
        trace.ended("failed", "kind=other stage=rest");
        assertEquals("ok cfg=" + CHILD + " from=network", trace.describe().get("load"));
    }

    @Test
    public void theAddressIsNotInTheFileAndNothingElseIsReadFromIt() throws Exception {
        ConfigTrace trace = process();
        trace.started(ADDRESS, false);
        trace.known(CFG);
        trace.ended("failed", "https://example.com/tv.json");
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertFalse(text, text.contains("example"));
        assertEquals("failed cfg=" + CFG, trace.describe().get("load"));
        for (String broken : new String[]{"", "loading", "loading|fetch|x|1|", "ok|plugin|" + CFG + "|1|https://example.com", "\u0000\u0000"}) {
            Files.write(file.toPath(), broken.getBytes(StandardCharsets.UTF_8));
            assertEquals(Map.of(), process().describe());
        }
    }
}
