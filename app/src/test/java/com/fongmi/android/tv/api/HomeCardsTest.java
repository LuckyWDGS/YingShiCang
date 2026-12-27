package com.fongmi.android.tv.api;

import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.bean.Vod;
import com.google.gson.Gson;

import org.junit.After;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class HomeCardsTest {

    private final ExecutorService workers = Executors.newCachedThreadPool();

    @After
    public void stop() {
        workers.shutdownNow();
    }

    @Test
    public void withoutASecondListTheFirstStaysWhole() {
        List<Vod> home = List.of(movie("a"), action("login"), folder("drive"));
        assertEquals("a,login,drive", ids(HomeCards.merge(home, List.of())));
    }

    @Test
    public void theSecondListTakesThePlaceOfTheFilmsButNotOfActionsAndFolders() {
        List<Vod> home = List.of(movie("a"), action("login"), movie("b"), folder("drive"));
        assertEquals("login,drive,c,d", ids(HomeCards.merge(home, List.of(movie("c"), movie("d")))));
    }

    @Test
    public void whatBothListsHaveIsThereOnce() {
        List<Vod> home = List.of(action("login"), folder("drive"));
        assertEquals("drive,login,c", ids(HomeCards.merge(home, List.of(folder("drive"), action("login"), movie("c")))));
    }

    @Test
    public void aFilmWithTheIdOfAFolderIsNotThatFolder() {
        assertEquals("1,1", ids(HomeCards.merge(List.of(folder("1")), List.of(movie("1")))));
    }

    @Test
    public void emptyPlacesInAListAreLeftOut() {
        assertEquals("login,c", ids(HomeCards.merge(Arrays.asList(null, action("login")), Arrays.asList(movie("c"), null))));
        assertEquals("a", ids(HomeCards.merge(Arrays.asList(movie("a"), null), Arrays.asList((Vod) null))));
    }

    @Test
    public void aSecondCallThatFailsGivesNothingInsteadOfFailingThePage() throws Exception {
        assertEquals("", HomeCards.video(workers, 5000, () -> { throw new java.io.IOException("refused"); }));
        assertEquals("", HomeCards.video(workers, 5000, () -> { throw new NoSuchMethodError("homeVideoContent"); }));
        assertEquals("{}", HomeCards.video(workers, 5000, () -> "{}"));
    }

    @Test
    public void aSecondCallWithoutAnAnswerIsGivenUpAndNotKeptAtIt() throws Exception {
        CountDownLatch interrupted = new CountDownLatch(1);
        long start = System.nanoTime();
        assertEquals("", HomeCards.video(workers, 100, () -> silent(interrupted)));
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 5000);
        assertTrue("The plugin still runs", interrupted.await(2, TimeUnit.SECONDS));
    }

    @Test
    public void leavingThePageEndsTheSecondCallToo() throws Exception {
        CountDownLatch started = new CountDownLatch(1), interrupted = new CountDownLatch(1), ended = new CountDownLatch(1);
        AtomicBoolean asEmpty = new AtomicBoolean();
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread page = new Thread(() -> {
            try {
                HomeCards.video(workers, 60_000, () -> {
                    started.countDown();
                    return silent(interrupted);
                });
                asEmpty.set(true);
            } catch (Throwable e) {
                error.set(e);
            }
            ended.countDown();
        });
        page.start();
        assertTrue(started.await(2, TimeUnit.SECONDS));
        page.interrupt();
        assertTrue(ended.await(2, TimeUnit.SECONDS));
        if (asEmpty.get()) fail("A page that was left is not one without cards");
        assertTrue(error.get() instanceof InterruptedException);
        assertTrue("The plugin still runs", interrupted.await(2, TimeUnit.SECONDS));
    }

    @Test
    public void bothCallsFitIntoWhatThePageWaits() {
        assertEquals(10_000, HomeCards.videoMs(Constant.TIMEOUT_VOD - 500));
        for (long left : new long[]{Constant.TIMEOUT_VOD, 15_000, 11_000, 5_000, 1_000, 0, -10_000}) {
            assertTrue(HomeCards.videoMs(left) >= 0);
            assertTrue("Nothing left to hand the first answer over, " + left, HomeCards.videoMs(left) == 0 || HomeCards.videoMs(left) < left);
        }
        assertEquals(0, HomeCards.videoMs(1_000));
    }

    /** Counted from the first call, the second one had its ten seconds however long both had waited for a thread before. */
    @Test
    public void aLongWaitForAThreadIsTakenFromTheSecondCall() {
        long queued = 22_000, first = 1_000, left = Constant.TIMEOUT_VOD - queued - first;
        assertEquals(5_000, HomeCards.videoMs(left));
    }

    @Test
    public void withNoTimeLeftTheSecondCallIsNotMade() throws Exception {
        AtomicBoolean asked = new AtomicBoolean();
        assertEquals("", HomeCards.video(workers, 0, () -> {
            asked.set(true);
            return "{}";
        }));
        workers.shutdown();
        assertTrue(workers.awaitTermination(2, TimeUnit.SECONDS));
        assertEquals(false, asked.get());
    }

    private static String silent(CountDownLatch interrupted) throws InterruptedException {
        try {
            new CountDownLatch(1).await();
            return "never";
        } catch (InterruptedException e) {
            interrupted.countDown();
            throw e;
        }
    }

    private static String ids(List<Vod> items) {
        return String.join(",", items.stream().map(item -> item.isAction() ? item.getAction() : item.getId()).toList());
    }

    private static Vod movie(String id) {
        return new Gson().fromJson("{\"vod_id\":\"" + id + "\"}", Vod.class);
    }

    private static Vod folder(String id) {
        return new Gson().fromJson("{\"vod_id\":\"" + id + "\",\"vod_tag\":\"folder\"}", Vod.class);
    }

    private static Vod action(String action) {
        return new Gson().fromJson("{\"vod_id\":\"\",\"action\":\"" + action + "\"}", Vod.class);
    }
}
