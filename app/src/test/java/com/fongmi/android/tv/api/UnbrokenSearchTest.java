package com.fongmi.android.tv.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class UnbrokenSearchTest {

    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    private final ExecutorService pages = Executors.newCachedThreadPool();
    private final CountDownLatch begun = new CountDownLatch(1), answer = new CountDownLatch(1), over = new CountDownLatch(1);
    private final AtomicBoolean broken = new AtomicBoolean();

    @After
    public void stop() {
        answer.countDown();
        worker.shutdownNow();
        pages.shutdownNow();
    }

    /** The plugin's search: it notices when its thread is interrupted. */
    private String search() {
        begun.countDown();
        try {
            assertTrue(answer.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            broken.set(true);
        }
        over.countDown();
        return "found";
    }

    @Test
    public void whatItFindsAndWhatItComplainsOfAreHandedOn() throws Exception {
        assertEquals("found", UnbrokenSearch.call(worker, new SearchRequestScope(5000), () -> "found"));
        IOException complaint = new IOException("Empty source response");
        assertSame(complaint, assertThrows(IOException.class, () -> UnbrokenSearch.call(worker, new SearchRequestScope(5000), () -> { throw complaint; })));
        AssertionError error = new AssertionError();
        assertSame(error, assertThrows(AssertionError.class, () -> UnbrokenSearch.call(worker, new SearchRequestScope(5000), () -> { throw error; })));
    }

    @Test
    public void aPageThatIsLeftDoesNotBreakItOff() throws Exception {
        SearchRequestScope scope = new SearchRequestScope(10_000);
        Future<String> page = pages.submit(() -> UnbrokenSearch.call(worker, scope, this::search));
        assertTrue(begun.await(5, TimeUnit.SECONDS));
        // As the page's tasks are called off (ViewModelTaskRunner.cancelAll).
        scope.close();
        page.cancel(true);
        pages.shutdown();
        assertTrue("the page's thread is free at once", pages.awaitTermination(2, TimeUnit.SECONDS));
        assertEquals("still searching", 1, over.getCount());
        answer.countDown();
        assertTrue(over.await(5, TimeUnit.SECONDS));
        assertFalse(broken.get());
    }

    @Test
    public void aScopeThatClosesOrRunsOutEndsTheWaitOnly() throws Exception {
        SearchRequestScope brief = new SearchRequestScope(200);
        long started = System.nanoTime();
        // The reminder ends its round at this, and does not take the titles still waiting for ones that failed.
        TimeoutException late = assertThrows(TimeoutException.class, () -> UnbrokenSearch.call(worker, brief, this::search));
        assertEquals("Search deadline exceeded", late.getMessage());
        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(3));
        assertEquals(1, over.getCount());
        answer.countDown();
        assertTrue(over.await(5, TimeUnit.SECONDS));
        assertFalse(broken.get());
    }

    @Test
    public void oneThatHasNotBegunIsDropped() throws Exception {
        Future<String> first = pages.submit(() -> UnbrokenSearch.call(worker, new SearchRequestScope(10_000), this::search));
        assertTrue(begun.await(5, TimeUnit.SECONDS));
        AtomicInteger asked = new AtomicInteger();
        SearchRequestScope waiting = new SearchRequestScope(10_000);
        Future<Integer> second = pages.submit(() -> UnbrokenSearch.call(worker, waiting, asked::incrementAndGet));
        while (worker.getQueue().isEmpty()) Thread.sleep(5);
        waiting.close();
        ExecutionException left = assertThrows(ExecutionException.class, () -> second.get(2, TimeUnit.SECONDS));
        assertTrue(left.getCause() instanceof InterruptedIOException);
        worker.purge();
        assertTrue("called off, it does not wait for its turn", worker.getQueue().isEmpty());
        answer.countDown();
        assertEquals("found", first.get(5, TimeUnit.SECONDS));
        assertEquals("the next is not held up", "next", UnbrokenSearch.call(worker, new SearchRequestScope(5000), () -> "next"));
        assertEquals(0, asked.get());
    }
}
