package com.fongmi.android.tv.api;

import org.junit.After;
import org.junit.Test;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class PluginStartsTest {

    private static final PluginStarts.Turn AT_ONCE = new PluginStarts.Turn() {
        @Override public <T> T take(Callable<T> start) throws Exception { return start.call(); }
    };

    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final ExecutorService searches = Executors.newFixedThreadPool(2);
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();

    @After
    public void tearDown() {
        workers.shutdownNow();
        searches.shutdownNow();
        timer.shutdownNow();
    }

    @Test
    public void aStartUnderWayEndsAlthoughItsSearchWasLeft() throws Exception {
        PluginStarts starts = new PluginStarts(workers, timer, 10_000);
        CountDownLatch begun = new CountDownLatch(1), goOn = new CountDownLatch(1), ended = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        Future<String> search = searches.submit(() -> starts.start(AT_ONCE, 10_000, () -> {
            begun.countDown();
            try { goOn.await(); } catch (InterruptedException cut) { interrupted.set(true); }
            ended.countDown();
            return "plugin";
        }));
        assertTrue(begun.await(2, TimeUnit.SECONDS));
        search.cancel(true);
        goOn.countDown();
        assertTrue(ended.await(2, TimeUnit.SECONDS));
        assertFalse(interrupted.get());
    }

    @Test
    public void aSourceOutOfTimeSaysSoAndItsPluginStillStarts() throws Exception {
        PluginStarts starts = new PluginStarts(workers, timer, 10_000);
        CountDownLatch goOn = new CountDownLatch(1), ended = new CountDownLatch(1);
        try {
            starts.start(AT_ONCE, 50, () -> { goOn.await(); ended.countDown(); return "plugin"; });
            fail("it has not started yet");
        } catch (java.io.InterruptedIOException late) {
            assertEquals("Search deadline exceeded", late.getMessage());
        }
        goOn.countDown();
        assertTrue(ended.await(2, TimeUnit.SECONDS));
    }

    @Test
    public void oneStillWaitingForItsTurnIsNotStartedAnyMore() throws Exception {
        ExecutorService single = Executors.newSingleThreadExecutor();
        PluginStarts starts = new PluginStarts(single, timer, 10_000);
        CountDownLatch begun = new CountDownLatch(1), goOn = new CountDownLatch(1);
        AtomicBoolean second = new AtomicBoolean();
        try {
            searches.submit(() -> starts.start(AT_ONCE, 10_000, () -> { begun.countDown(); goOn.await(); return ""; }));
            assertTrue(begun.await(2, TimeUnit.SECONDS));
            try {
                starts.start(AT_ONCE, 50, () -> { second.set(true); return ""; });
                fail("it had no turn");
            } catch (java.io.InterruptedIOException expected) { }
            goOn.countDown();
            single.shutdown();
            assertTrue(single.awaitTermination(2, TimeUnit.SECONDS));
            assertFalse(second.get());
        } finally { goOn.countDown(); single.shutdownNow(); }
    }

    @Test
    public void oneThatNeverEndsIsInterruptedAfterItsOwnLimit() throws Exception {
        PluginStarts starts = new PluginStarts(workers, timer, 100);
        CountDownLatch interrupted = new CountDownLatch(1);
        try {
            starts.start(AT_ONCE, 20, () -> {
                try { Thread.sleep(60_000); } catch (InterruptedException cut) { interrupted.countDown(); throw cut; }
                return "";
            });
            fail("it never ends");
        } catch (java.io.InterruptedIOException expected) { }
        assertTrue(interrupted.await(2, TimeUnit.SECONDS));
    }

    @Test
    public void aFailedStartIsToldAsItWas() throws Exception {
        PluginStarts starts = new PluginStarts(workers, timer, 10_000);
        assertEquals("plugin", starts.start(AT_ONCE, 1_000, () -> "plugin"));
        try {
            starts.start(AT_ONCE, 1_000, () -> { throw new IllegalStateException("源插件初始化失败"); });
            fail("it failed");
        } catch (IllegalStateException failed) {
            assertEquals("源插件初始化失败", failed.getMessage());
        }
    }
}
