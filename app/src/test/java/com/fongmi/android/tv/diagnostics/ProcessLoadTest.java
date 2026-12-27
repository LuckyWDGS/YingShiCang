package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class ProcessLoadTest {

    @Test
    public void onlyARunOutOfMemoryIsDescribed() {
        assertTrue(ProcessLoad.exhausted(new OutOfMemoryError("pthread_create (1040KB stack) failed: Try again")));
        // Glide wraps what it catches in an error of its own.
        assertTrue(ProcessLoad.exhausted(new RuntimeException("Unexpected exception thrown by non-Glide code", new OutOfMemoryError())));
        assertFalse(ProcessLoad.exhausted(new IllegalStateException(new StackOverflowError())));
        assertFalse(ProcessLoad.exhausted(null));
    }

    @Test
    public void theKernelsOwnNumbersAreRead() throws Exception {
        String status = "Name:\tcom.fongmi\nVmPeak:\t 9 kB\nVmSize:\t18874368 kB\nVmRSS:\t  1280000 kB\nThreads:\t812\n";
        assertEquals("812", ProcessLoad.field(status, "Threads"));
        assertEquals("18874368", ProcessLoad.field(status, "VmSize"));
        assertEquals("?", ProcessLoad.field("", "Threads"));
        assertEquals(3, ProcessLoad.lines(new ByteArrayInputStream("a-b r-xp\nc-d rw-p\ne-f ---p\n".getBytes(StandardCharsets.US_ASCII))));
    }

    @Test
    public void theCrashTrailTakesTheThreadsAndTheAddressSpaceOnly() {
        assertEquals("812/18432", ProcessLoad.brief("VmPeak:\t 9 kB\nVmSize:\t18874368 kB\nThreads:\t812\n"));
        // One without the other would read as a full answer.
        assertEquals("", ProcessLoad.brief("Threads:\t812\n"));
        assertEquals("", ProcessLoad.brief(""));
    }

    @Test
    public void threadsAreCountedByFamily() {
        assertEquals("pool-thread:3,OkHttp:2,quickjs-timer:1", ProcessLoad.families(List.of("pool-1-thread-1", "pool-12-thread-3",
                "OkHttp Dispatcher", "quickjs-timer", "pool-7-thread-1", "OkHttp TaskRunner")));
    }

    /** Diagnostic lines carry no address or title, and thread names may hold either. */
    @Test
    public void aThreadNameGivesAwayNoAddressOrTitle() {
        assertEquals("OkHttp", ProcessLoad.family("OkHttp https://user.example.com/a?token=1"));
        assertEquals("other", ProcessLoad.family("user.example.com"));
        assertEquals("other", ProcessLoad.family("10.0.0.7:9978"));
        assertEquals("search", ProcessLoad.family("search-片名"));
        assertEquals("other", ProcessLoad.family("片名"));
        assertEquals("Binder", ProcessLoad.family("Binder:4321_7"));
        assertEquals("other", ProcessLoad.family(""));
        assertEquals(24, ProcessLoad.family("a".repeat(80)).length());
    }

    /** Where nothing can be read (here: no /proc on Windows), the line is still written. */
    @Test
    public void whatCannotBeReadIsMarked() {
        String line = ProcessLoad.describe();
        assertTrue(line, line.startsWith("heap="));
        assertTrue(line, line.contains(" threads="));
    }
}
