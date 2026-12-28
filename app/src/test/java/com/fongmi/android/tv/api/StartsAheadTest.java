package com.fongmi.android.tv.api;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StartsAheadTest {

    private static final int TURNS = 2;

    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final ExecutorService lanes = Executors.newCachedThreadPool();
    private final ExecutorService searches = Executors.newCachedThreadPool();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final Semaphore permits = new Semaphore(TURNS, true);
    private final PluginStarts starts = new PluginStarts(workers, timer, permits, TURNS, 10_000);
    private final AtomicLong configuration = new AtomicLong(1);
    private final List<String> begun = new CopyOnWriteArrayList<>();
    private final List<String> lines = new CopyOnWriteArrayList<>();
    // How often the queue took one of its plugins up.
    private final AtomicInteger looks = new AtomicInteger();

    @After
    public void tearDown() {
        workers.shutdownNow();
        lanes.shutdownNow();
        searches.shutdownNow();
        timer.shutdownNow();
    }

    private StartsAhead queue(int lanes) {
        return new StartsAhead(starts, this.lanes, lanes, configuration::get, lines::add);
    }

    /** A plugin whose start goes on until it is told to end. */
    private final class Slow implements Callable<Object> {
        final String name;
        final CountDownLatch goOn = new CountDownLatch(1);
        final AtomicBoolean ended = new AtomicBoolean(), interrupted = new AtomicBoolean();

        Slow(String name) {
            this.name = name;
        }

        @Override public Object call() {
            begun.add(name);
            try { goOn.await(); } catch (InterruptedException cut) { interrupted.set(true); }
            ended.set(true);
            return name;
        }

        StartsAhead.Plugin plugin() {
            return new StartsAhead.Plugin(name, () -> false, this);
        }
    }

    private StartsAhead.Plugin quick(String name) {
        return new StartsAhead.Plugin(name, () -> { looks.incrementAndGet(); return begun.contains(name); }, () -> { begun.add(name); return name; });
    }

    private List<StartsAhead.Plugin> quick(String prefix, int count) {
        List<StartsAhead.Plugin> plugins = new ArrayList<>();
        for (int i = 0; i < count; i++) plugins.add(quick(prefix + i));
        return plugins;
    }

    private static void until(String what, BooleanSupplier there) throws InterruptedException {
        for (int i = 0; i < 200 && !there.getAsBoolean(); i++) Thread.sleep(10);
        assertTrue(what, there.getAsBoolean());
    }

    /** A search that waits for its plugin by now: a time to give it was too short on a busy machine. */
    private <T> Future<T> joins(Callable<T> search) throws InterruptedException {
        java.util.concurrent.atomic.AtomicReference<Thread> thread = new java.util.concurrent.atomic.AtomicReference<>();
        Future<T> asked = searches.submit(() -> { thread.set(Thread.currentThread()); return search.call(); });
        until("the search waits", () -> thread.get() != null && thread.get().getState() == Thread.State.TIMED_WAITING);
        return asked;
    }

    private void untilBegun(String... names) throws InterruptedException {
        until(List.of(names) + " but " + begun, () -> begun.equals(List.of(names)));
    }

    /** Long enough for one more to begin, if one could. */
    private void nothingMoreBegins() throws InterruptedException {
        List<String> before = List.copyOf(begun);
        Thread.sleep(100);
        assertEquals(before, begun);
    }

    /** The page asks for its plugins while it is being made, before it is on the screen. */
    @Test
    public void nothingBeginsBeforeThePageIsThere() throws Exception {
        StartsAhead queue = queue(1);
        queue.add(1, quick("p", 3));
        nothingMoreBegins();
        queue.shown();
        untilBegun("p0", "p1", "p2");
        assertEquals("the first time is no return", List.of(), lines);
    }

    @Test
    public void underAFilmNothingFurtherBeginsAndTheReturnGoesOnThere() throws Exception {
        StartsAhead queue = queue(1);
        Slow slow = new Slow("slow");
        queue.add(1, List.of(quick("p0"), slow.plugin(), quick("p2"), quick("p3")));
        queue.shown();
        untilBegun("p0", "slow");
        queue.hidden();
        assertEquals(List.of("outcome=paused left=2"), lines);
        slow.goOn.countDown();
        until("the one under way ends", slow.ended::get);
        assertFalse(slow.interrupted.get());
        nothingMoreBegins();
        queue.shown();
        untilBegun("p0", "slow", "p2", "p3");
        assertEquals(List.of("outcome=paused left=2", "outcome=resumed left=2"), lines);
    }

    /** Leaving and returning while the same start goes on makes no second lane beside it. */
    @Test
    public void aShortWayOutAndBackStartsNoMoreAtOnce() throws Exception {
        StartsAhead queue = queue(1);
        Slow slow = new Slow("slow");
        queue.add(1, List.of(slow.plugin(), quick("p1")));
        queue.shown();
        untilBegun("slow");
        for (int i = 0; i < 3; i++) { queue.hidden(); queue.shown(); }
        nothingMoreBegins();
        slow.goOn.countDown();
        untilBegun("slow", "p1");
    }

    /** The results come on the screen before the search page has left it. */
    @Test
    public void fromTheSearchPageToItsResultsThereIsNoGap() throws Exception {
        StartsAhead queue = queue(1);
        Slow slow = new Slow("slow");
        queue.add(1, List.of(slow.plugin(), quick("p1"), quick("p2")));
        queue.shown();
        untilBegun("slow");
        queue.shown();
        queue.hidden();
        assertTrue(queue.isShown());
        slow.goOn.countDown();
        untilBegun("slow", "p1", "p2");
        queue.hidden();
        assertFalse(queue.isShown());
        assertEquals("nothing was left", List.of(), lines);
    }

    /** All turns are taken by what a search starts: what waits behind it is not begun when its turn comes under a film. */
    @Test
    public void oneStillWaitingForItsTurnIsPutOff() throws Exception {
        StartsAhead queue = queue(2);
        permits.acquire(TURNS);
        queue.add(1, quick("p", 3));
        queue.shown();
        until("two wait for a turn", () -> permits.getQueueLength() == 2);
        queue.hidden();
        assertEquals("those two are still to be started", List.of("outcome=paused left=3"), lines);
        permits.release(TURNS);
        until("the turns are given back", () -> permits.availablePermits() == TURNS && permits.getQueueLength() == 0);
        nothingMoreBegins();
        assertEquals(List.of(), begun);
        assertEquals("nor are they taken up again", 2, looks.get());
        queue.shown();
        until("all are started now", () -> begun.size() == 3);
        assertEquals(List.of("outcome=paused left=3", "outcome=resumed left=3"), lines);
    }

    /** Sources asked before the results were left are still answered; the plugin they need may be one of the queue's. */
    @Test
    public void aSearchThatJoinedAStartAheadIsNotHeld() throws Exception {
        StartsAhead queue = queue(1);
        permits.acquire(TURNS);
        queue.add(1, quick("p", 2));
        queue.shown();
        until("it waits for a turn", () -> permits.getQueueLength() == 1);
        Future<String> search = joins(() -> queue.start("p0", () -> 5_000L, () -> "a start of its own"));
        queue.hidden();
        permits.release(TURNS);
        assertEquals("p0", search.get(2, TimeUnit.SECONDS));
        nothingMoreBegins();
        assertEquals("only the one it needs", List.of("p0"), begun);
    }

    /** Its search was called off before the plugin had its turn: the page is still there, and starts it ahead after all. */
    @Test
    public void oneASearchTookAndGaveUpIsStartedAheadAfterAll() throws Exception {
        StartsAhead queue = queue(1);
        permits.acquire(TURNS);
        Future<String> search = joins(() -> queue.start("p0", () -> 5_000L, () -> "a start of its own"));
        queue.add(1, quick("p", 2));
        queue.shown();
        until("p0 is passed over, p1 waits for a turn", () -> looks.get() == 2 && permits.getQueueLength() == 2);
        search.cancel(true);
        until("the search is gone", () -> permits.getQueueLength() == 1);
        permits.release(TURNS);
        untilBegun("p1", "p0");
        nothingMoreBegins();
    }

    @Test
    public void whatASearchNeedsStartsWithoutThePages() throws Exception {
        StartsAhead queue = queue(1);
        queue.add(1, quick("p", 2));
        assertEquals("needed", queue.start("p1", () -> 2_000L, () -> { begun.add("p1"); return "needed"; }));
        nothingMoreBegins();
        queue.shown();
        untilBegun("p1", "p0");
    }

    /** What is put off has no plugin to give: a search that joined it in that very moment has one started for itself. */
    @Test
    public void oneThatWasPutOffAnswersNoSearch() throws Exception {
        StartsAhead queue = queue(1);
        CountDownLatch asked = new CountDownLatch(1), goOn = new CountDownLatch(1);
        lanes.execute(() -> {
            try { starts.ahead("p", () -> { asked.countDown(); goOn.await(); return null; }); } catch (Exception ignored) { }
        });
        assertTrue(asked.await(2, TimeUnit.SECONDS));
        Future<String> search = joins(() -> queue.start("p", () -> 5_000L, () -> "a start of its own"));
        goOn.countDown();
        assertEquals("a start of its own", search.get(2, TimeUnit.SECONDS));
    }

    @Test
    public void anotherConfigurationEndsTheQueue() throws Exception {
        StartsAhead queue = queue(1);
        Slow old = new Slow("old");
        queue.add(1, List.of(old.plugin(), quick("old1"), quick("old2")));
        queue.shown();
        untilBegun("old");
        queue.hidden();
        configuration.set(2);
        queue.shown();
        assertEquals("nothing goes on", List.of("outcome=paused left=2"), lines);
        queue.add(2, quick("new", 2));
        old.goOn.countDown();
        untilBegun("old", "new0", "new1");
    }

    @Test
    public void aConfigurationLoadedMeanwhileEndsItWithoutTheNextPage() throws Exception {
        StartsAhead queue = queue(1);
        permits.acquire(TURNS);
        queue.add(1, quick("old", 2));
        queue.shown();
        until("it waits for a turn", () -> permits.getQueueLength() == 1);
        configuration.set(2);
        permits.release(TURNS);
        until("the turn is given back", () -> permits.availablePermits() == TURNS && permits.getQueueLength() == 0);
        nothingMoreBegins();
        assertEquals(1, looks.get());
        queue.hidden();
        assertEquals(List.of(), begun);
        assertEquals(List.of(), lines);
    }

    @Test
    public void onesThatRunAreSkippedAndAFailureEndsNothing() throws Exception {
        StartsAhead queue = queue(1);
        StartsAhead.Plugin there = new StartsAhead.Plugin("there", () -> true, () -> begun.add("there"));
        StartsAhead.Plugin failing = new StartsAhead.Plugin("failing", () -> false, () -> { begun.add("failing"); throw new UnsatisfiedLinkError(); });
        queue.add(1, List.of(there, failing, quick("last")));
        queue.shown();
        untilBegun("failing", "last");
        until("every turn is back", () -> permits.availablePermits() == TURNS);
        queue.hidden();
        assertEquals(List.of(), lines);
    }

    /** The page opened again asks for the 短剧漫剧 plugin once more, first as before. */
    @Test
    public void theOneAskedForFirstGoesFirstAndOnlyOnce() throws Exception {
        StartsAhead queue = queue(1);
        Slow drama = new Slow("drama");
        queue.add(1, quick("p", 2));
        queue.addFirst(1, drama.plugin());
        queue.addFirst(1, drama.plugin());
        drama.goOn.countDown();
        queue.shown();
        untilBegun("drama", "p0", "p1");
        nothingMoreBegins();
    }
}
