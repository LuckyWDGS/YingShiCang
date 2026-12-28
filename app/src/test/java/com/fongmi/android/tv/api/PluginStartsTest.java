package com.fongmi.android.tv.api;

import org.junit.After;
import org.junit.Test;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class PluginStartsTest {

    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final ExecutorService searches = Executors.newCachedThreadPool();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();

    @After
    public void tearDown() {
        workers.shutdownNow();
        searches.shutdownNow();
        timer.shutdownNow();
    }

    private PluginStarts starts(Semaphore permits, int spare) {
        return new PluginStarts(workers, timer, permits, spare, 10_000);
    }

    /** A plugin that is being started until it is told to end. */
    private static final class Slow implements Callable<String> {
        final CountDownLatch begun = new CountDownLatch(1), goOn = new CountDownLatch(1), ended = new CountDownLatch(1);
        final AtomicInteger times = new AtomicInteger();
        final AtomicBoolean interrupted = new AtomicBoolean();

        @Override public String call() {
            times.incrementAndGet();
            begun.countDown();
            try { goOn.await(); } catch (InterruptedException cut) { interrupted.set(true); }
            ended.countDown();
            return "plugin";
        }

        void awaitBegun() throws InterruptedException {
            assertTrue(begun.await(2, TimeUnit.SECONDS));
        }

        void end() throws InterruptedException {
            goOn.countDown();
            assertTrue(ended.await(2, TimeUnit.SECONDS));
        }
    }

    private static void outOfTime(PluginStarts starts, Object plugin, Callable<String> start) throws Exception {
        outOfTime(starts, plugin, 50, start);
    }

    private static void outOfTime(PluginStarts starts, Object plugin, long waitMs, Callable<String> start) throws Exception {
        try {
            starts.start(plugin, waitMs, start);
            fail("it has not started yet");
        } catch (java.io.InterruptedIOException late) {
            assertEquals("Search deadline exceeded", late.getMessage());
        }
    }

    /** Its search ends once it is being started. */
    private void leftUnderWay(PluginStarts starts, Object plugin, Slow slow) throws Exception {
        Future<String> search = searches.submit(() -> starts.start(plugin, 10_000, slow));
        slow.awaitBegun();
        search.cancel(true);
    }

    /** All are back, and not one more. */
    private static void assertAllBack(int count, Semaphore permits) throws Exception {
        for (int i = 0; i < 100 && permits.availablePermits() != count; i++) Thread.sleep(20);
        Thread.sleep(50);
        assertEquals(count, permits.availablePermits());
    }

    @Test
    public void aStartUnderWayEndsAlthoughItsSearchWasLeft() throws Exception {
        PluginStarts starts = starts(new Semaphore(4, true), 4);
        Slow plugin = new Slow();
        leftUnderWay(starts, "a", plugin);
        plugin.end();
        assertFalse(plugin.interrupted.get());
    }

    @Test
    public void aSourceOutOfTimeSaysSoAndItsPluginStillStarts() throws Exception {
        PluginStarts starts = starts(new Semaphore(4, true), 4);
        Slow plugin = new Slow();
        outOfTime(starts, "a", 300, plugin);
        plugin.end();
        assertFalse(plugin.interrupted.get());
    }

    /** Four plugins of 25 s each on a 2 GB TV: the fifth source had 5 s of its 15 left when it came to its turn. */
    @Test
    public void slowStartsDoNotKeepTheTurnsOfTheSourcesAfterThem() throws Exception {
        Semaphore permits = new Semaphore(4, true);
        PluginStarts starts = starts(permits, 4);
        Slow[] slow = {new Slow(), new Slow(), new Slow(), new Slow()};
        for (int i = 0; i < slow.length; i++) outOfTime(starts, i, 300, slow[i]);
        assertEquals("fifth", starts.start("fifth", 2_000, () -> "fifth"));
        for (Slow plugin : slow) {
            assertEquals("they go on", 1, plugin.ended.getCount());
            plugin.end();
            assertFalse(plugin.interrupted.get());
        }
        assertAllBack(4, permits);
    }

    /** Back, and another search at once: the starts of the one before do not hold its turns until their time is over. */
    @Test
    public void aSearchThatWasLeftGivesItsTurnsToTheNext() throws Exception {
        Semaphore permits = new Semaphore(1, true);
        PluginStarts starts = starts(permits, 1);
        Slow slow = new Slow();
        leftUnderWay(starts, "a", slow);
        assertEquals("other", starts.start("other", 2_000, () -> "other"));
        slow.end();
        assertAllBack(1, permits);
    }

    @Test
    public void onlySoManyGoOnWithoutATurn() throws Exception {
        Semaphore permits = new Semaphore(1, true);
        PluginStarts starts = starts(permits, 1);
        Slow first = new Slow(), second = new Slow(), third = new Slow();
        leftUnderWay(starts, 1, first);
        leftUnderWay(starts, 2, second);
        outOfTime(starts, 3, third);
        assertEquals("one goes on without, the other holds the turn", 0, third.times.get());
        // The first is there: the second takes its place, and the turn is free.
        first.end();
        assertEquals("third", starts.start(3, 2_000, () -> "third"));
        second.end();
        assertAllBack(1, permits);
    }

    @Test
    public void onePluginIsStartedOnceForAllWhoAsk() throws Exception {
        Semaphore permits = new Semaphore(1, true);
        PluginStarts starts = starts(permits, 1);
        Slow plugin = new Slow();
        leftUnderWay(starts, "a", plugin);
        // The next search asks for it while it is still being started, and takes no turn for that.
        CountDownLatch asking = new CountDownLatch(1);
        Future<String> next = searches.submit(() -> { asking.countDown(); return starts.start("a", 10_000, plugin); });
        assertTrue(asking.await(2, TimeUnit.SECONDS));
        Thread.sleep(50);
        assertEquals("other", starts.start("other", 2_000, () -> "other"));
        plugin.end();
        assertEquals("plugin", next.get(2, TimeUnit.SECONDS));
        assertEquals(1, plugin.times.get());
        assertAllBack(1, permits);
        // One that has ended is asked of the loader again, which has it by then.
        String again = new String("again");
        assertSame(again, starts.start("a", 2_000, () -> again));
    }

    @Test
    public void oneStillWaitingForItsTurnIsNotStartedAnyMore() throws Exception {
        Semaphore permits = new Semaphore(1, true);
        PluginStarts starts = starts(permits, 1);
        Slow first = new Slow(), second = new Slow();
        Future<String> search = searches.submit(() -> starts.start("a", 10_000, first));
        first.awaitBegun();
        outOfTime(starts, "b", second);
        first.end();
        assertEquals("plugin", search.get(2, TimeUnit.SECONDS));
        assertAllBack(1, permits);
        assertEquals(0, second.times.get());
        assertEquals("asked for again it is", "b", starts.start("b", 2_000, () -> "b"));
    }

    /** Whoever still waits keeps it in the queue when another who asked has left. */
    @Test
    public void oneWaitedForByAnotherIsStillStarted() throws Exception {
        Semaphore permits = new Semaphore(1, true);
        PluginStarts starts = starts(permits, 1);
        Slow first = new Slow();
        searches.submit(() -> starts.start("a", 10_000, first));
        first.awaitBegun();
        CountDownLatch waiting = new CountDownLatch(1);
        Future<String> stays = searches.submit(() -> { waiting.countDown(); return starts.start("b", 10_000, () -> "b"); });
        assertTrue(waiting.await(2, TimeUnit.SECONDS));
        Thread.sleep(50);
        outOfTime(starts, "b", () -> "b");
        first.end();
        assertEquals("b", stays.get(2, TimeUnit.SECONDS));
        assertAllBack(1, permits);
    }

    @Test
    public void oneThatNeverEndsIsInterruptedAfterItsOwnLimit() throws Exception {
        Semaphore permits = new Semaphore(1, true);
        PluginStarts starts = new PluginStarts(workers, timer, permits, 1, 500);
        CountDownLatch interrupted = new CountDownLatch(1);
        outOfTime(starts, "a", 300, () -> {
            try { Thread.sleep(60_000); } catch (InterruptedException cut) { interrupted.countDown(); throw cut; }
            return "";
        });
        assertTrue(interrupted.await(2, TimeUnit.SECONDS));
        assertAllBack(1, permits);
    }

    /** The limit of the start before it on that thread came late, and it was cut short while it waited for its turn. */
    @Test
    public void oneCutShortInTheQueueIsStartedWhenAskedForAgain() throws Exception {
        Semaphore permits = new Semaphore(1, true);
        AtomicReference<Thread> worker = new AtomicReference<>();
        ExecutorService single = Executors.newSingleThreadExecutor(task -> { worker.set(new Thread(task)); return worker.get(); });
        try {
            PluginStarts starts = new PluginStarts(single, timer, permits, 1, 10_000);
            permits.acquire();
            Future<String> search = searches.submit(() -> starts.start("a", 10_000, () -> "a"));
            for (int i = 0; i < 100 && !permits.hasQueuedThreads(); i++) Thread.sleep(20);
            assertTrue(permits.hasQueuedThreads());
            worker.get().interrupt();
            try {
                search.get(2, TimeUnit.SECONDS);
                fail("it was cut short");
            } catch (java.util.concurrent.ExecutionException expected) { }
            permits.release();
            assertEquals("a", starts.start("a", 2_000, () -> "a"));
            assertAllBack(1, permits);
        } finally { single.shutdownNow(); }
    }

    @Test
    public void aFailedStartIsToldAsItWas() throws Exception {
        Semaphore permits = new Semaphore(1, true);
        PluginStarts starts = starts(permits, 1);
        assertEquals("plugin", starts.start("a", 1_000, () -> "plugin"));
        try {
            starts.start("a", 1_000, () -> { throw new IllegalStateException("源插件初始化失败"); });
            fail("it failed");
        } catch (IllegalStateException failed) {
            assertEquals("源插件初始化失败", failed.getMessage());
        }
        assertAllBack(1, permits);
    }

    /** Four slow plugins started while the word was typed: the search's own sources begin at once. */
    @Test
    public void aSearchDoesNotWaitForWhatWasStartedAheadOfIt() throws Exception {
        Semaphore permits = new Semaphore(2, true);
        PluginStarts starts = starts(permits, 2);
        Slow[] slow = {new Slow(), new Slow()};
        for (Slow plugin : slow) { workers.submit(() -> { starts.ahead(plugin, plugin); return null; }); plugin.awaitBegun(); }
        assertEquals("own", starts.start("own", 2_000, () -> "own"));
        for (Slow plugin : slow) {
            plugin.end();
            assertFalse(plugin.interrupted.get());
        }
        assertAllBack(2, permits);
    }

    /** A plugin the search needs and that was started ahead is started once, and is not given up with the search. */
    @Test
    public void aStartAheadIsSharedWithTheSearch() throws Exception {
        Semaphore permits = new Semaphore(1, true);
        PluginStarts starts = starts(permits, 1);
        Slow slow = new Slow();
        workers.submit(() -> { starts.ahead("a", slow); return null; });
        slow.awaitBegun();
        outOfTime(starts, "a", slow);
        slow.end();
        assertEquals(1, slow.times.get());
        assertAllBack(1, permits);
    }

    /** Queued before the search came, four slow ones had the next turns all the same. */
    @Test
    public void aStartAheadThatWasQueuedFirstTakesNoTurnFromASearch() throws Exception {
        Semaphore permits = new Semaphore(1, true);
        PluginStarts starts = starts(permits, 1);
        Slow first = new Slow(), ahead = new Slow();
        Future<?> other = workers.submit(() -> starts.start("first", 5_000, first));
        first.awaitBegun();
        workers.submit(() -> { starts.ahead("ahead", ahead); return null; });
        for (int i = 0; i < 100 && permits.getQueueLength() == 0; i++) Thread.sleep(10);
        Future<String> own = workers.submit(() -> starts.start("own", 2_000, () -> "own"));
        for (int i = 0; i < 100 && permits.getQueueLength() < 2; i++) Thread.sleep(10);
        first.end();
        other.get(2, TimeUnit.SECONDS);
        assertEquals("own", own.get(2, TimeUnit.SECONDS));
        ahead.awaitBegun();
        ahead.end();
        assertAllBack(1, permits);
    }

    /** One waiting for its turn keeps its place when a search that wanted it too has gone. */
    @Test
    public void aStartAheadStillInTheQueueStaysThere() throws Exception {
        Semaphore permits = new Semaphore(1, true);
        PluginStarts starts = starts(permits, 0);
        Slow first = new Slow(), ahead = new Slow();
        leftUnderWay(starts, "first", first);
        Future<?> waiting = workers.submit(() -> { starts.ahead("ahead", ahead); return null; });
        for (int i = 0; i < 100 && permits.getQueueLength() == 0; i++) Thread.sleep(10);
        outOfTime(starts, "ahead", ahead);
        first.end();
        ahead.awaitBegun();
        ahead.end();
        waiting.get(2, TimeUnit.SECONDS);
        assertAllBack(1, permits);
    }

    /** What was begun goes on by itself; one that waits for its turn is a search's, and may be called off with it. */
    @Test
    public void aheadSaysWhenAPluginIsLeftToASearch() throws Exception {
        Semaphore permits = new Semaphore(0);
        PluginStarts starts = new PluginStarts(workers, timer, permits, 1, 10_000);
        Future<?> search = workers.submit(() -> starts.start("a", 5_000, () -> "a"));
        for (int i = 0; i < 200 && permits.getQueueLength() == 0; i++) Thread.sleep(10);
        assertFalse(starts.ahead("a", () -> "a"));
        permits.release();
        search.get(5, TimeUnit.SECONDS);
        assertTrue(starts.ahead("a", () -> "a"));
    }
}
