package com.fongmi.android.tv.resource;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public class SourceBenchTest {

    private long now = 1_000_000;
    private String saved = "";

    private SourceBench bench() {
        return new SourceBench(() -> now, saved, value -> saved = value, message -> {});
    }

    private static void fail(SourceBench bench, String id, int rounds) {
        for (int i = 0; i < rounds; i++) bench.failed(id);
    }

    @Test
    public void aSourceRestsAfterThreeFailedRounds() {
        SourceBench bench = bench();
        fail(bench, "a", 2);
        assertFalse(bench.resting("a"));
        bench.failed("a");
        assertTrue(bench.resting("a"));
    }

    @Test
    public void anAnswerClearsTheCount() {
        SourceBench bench = bench();
        fail(bench, "a", 2);
        bench.answered("a");
        fail(bench, "a", 2);
        assertFalse(bench.resting("a"));
    }

    @Test
    public void afterItsRestOneMoreFailureRestsItAgain() {
        SourceBench bench = bench();
        fail(bench, "a", 3);
        now += SourceBench.REST_MS + 1;
        assertFalse(bench.resting("a"));
        bench.failed("a");
        assertTrue(bench.resting("a"));
    }

    @Test
    public void restingSourcesAreLeftOutUnlessAllAreResting() {
        SourceBench bench = bench();
        fail(bench, "a", 3);
        assertEquals(List.of("b"), bench.active(List.of("a", "b"), Function.identity()));
        fail(bench, "b", 3);
        assertEquals(List.of("a", "b"), bench.active(List.of("a", "b"), Function.identity()));
    }

    @Test
    public void aClockMovedBackDoesNotRestASourceForever() {
        SourceBench bench = bench();
        fail(bench, "a", 3);
        now -= SourceBench.REST_MS * 100;
        assertFalse(bench.resting("a"));
    }

    @Test
    public void restsSurviveARestart() {
        SourceBench bench = bench();
        fail(bench, "a", 3);
        fail(bench, "b", 2);
        SourceBench next = bench();
        assertTrue(next.resting("a"));
        next.failed("b");
        assertTrue(next.resting("b"));
    }

    /** Back during a search counts its failures on the main thread: nothing is written there, and once for all of them. */
    @Test
    public void aRoundIsWrittenOnceAndNotByTheCaller() {
        List<Runnable> later = new ArrayList<>();
        List<String> writes = new ArrayList<>(), lines = new ArrayList<>();
        SourceBench bench = new SourceBench(() -> now, "", writes::add, lines::add, later::add);
        List<String> ids = List.of("a", "b", "c", "d");
        for (int round = 0; round < SourceBench.FAILED_ROUNDS; round++) bench.failed(ids);
        assertTrue("known at once", bench.resting("d"));
        assertTrue(writes.isEmpty());
        assertTrue(lines.isEmpty());
        assertEquals("one write is enough for what waits", 1, later.size());
        later.remove(0).run();
        assertEquals(1, writes.size());
        assertEquals("each is named", 4, lines.size());
        SourceBench next = new SourceBench(() -> now, writes.get(0), writes::add, lines::add, later::add);
        for (String id : ids) assertTrue(next.resting(id));
        bench.answered("a");
        assertEquals("a later change is written again", 1, later.size());
        later.remove(0).run();
        assertFalse(new SourceBench(() -> now, writes.get(1), writes::add, lines::add, later::add).resting("a"));
        assertEquals("and nothing is said twice", 4, lines.size());
    }

    @Test
    public void aRoundWithNothingNewIsNotWritten() {
        List<String> writes = new ArrayList<>();
        SourceBench bench = new SourceBench(() -> now, "", writes::add, message -> {});
        fail(bench, "a", 3);
        writes.clear();
        bench.failed(List.of("a", ""));
        bench.failed(List.of());
        assertTrue(writes.isEmpty());
    }

    @Test
    public void aSourceIsLostUntilItAnswers() {
        SourceBench bench = bench();
        assertFalse(bench.wasLost("a"));
        bench.lost(List.of("a", "b"), List.of("a", "b"));
        assertTrue(bench.wasLost("a"));
        bench.answered("a");
        assertFalse(bench.wasLost("a"));
        assertTrue(bench.wasLost("b"));
        assertFalse("in memory only", bench().wasLost("b"));
    }

    /** Reached again, though what it said was of no use: the next time it is cut off is a new one. */
    @Test
    public void aSourceThatFailsInAnotherWayIsNoLongerLost() {
        SourceBench bench = bench();
        bench.lost(List.of("a", "b"), List.of("a", "b"));
        bench.lost(List.of("b"), List.of("a", "b"));
        assertFalse(bench.wasLost("a"));
        assertTrue(bench.wasLost("b"));
    }

    @Test
    public void aDamagedSaveStartsClean() {
        saved = "{not json";
        assertFalse(bench().resting("a"));
    }
}
