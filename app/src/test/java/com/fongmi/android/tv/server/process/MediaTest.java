package com.fongmi.android.tv.server.process;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class MediaTest {

    @Test
    public void whatTheMainThreadSaysIsTheAnswer() {
        assertEquals("said", Media.ask(Runnable::run, () -> "said", 1_000));
        assertEquals("from another thread", "said", Media.ask(task -> new Thread(task).start(), () -> "said", 5_000));
    }

    @Test
    public void aMainThreadThatIsStuckIsNotWaitedForWithoutEnd() {
        List<Runnable> queue = new ArrayList<>();
        List<String> asked = new ArrayList<>();
        long start = System.nanoTime();
        assertEquals("{}", Media.ask(queue::add, () -> {
            asked.add("late");
            return "said";
        }, 50));
        assertTrue(System.nanoTime() - start < 5_000_000_000L);
        // It comes to the request after all: nobody waits for that any more.
        queue.forEach(Runnable::run);
        assertEquals(List.of(), asked);
    }

    @Test
    public void aPlayerThatCannotBeAskedPlaysNothing() {
        assertEquals("{}", Media.ask(Runnable::run, () -> {
            throw new IllegalStateException("released meanwhile");
        }, 1_000));
    }
}
