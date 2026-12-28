package com.fongmi.android.tv.api.compat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class AiDramaIdentityTest {

    /** By its name alone it is the plugin's: android.jar's own cannot be made in a JVM test. */
    private static final class JSONException extends Exception {
        JSONException(String message) { super(message); }
    }

    private static final String EMPTY = "End of input at character 0 of ";

    private long now;
    private final List<String> lines = new ArrayList<>();
    private final AiDramaIdentity identity = new AiDramaIdentity(() -> now, lines::add);

    // The plugin's server: the first devices are refused, each failed search has the plugin register the next.
    private int device;
    private int details;

    private Callable<String> detail(int refused) {
        return () -> {
            details++;
            if (device < refused) throw new JSONException(EMPTY);
            return "device " + device;
        };
    }

    private Callable<String> failedSearch() {
        return () -> {
            device++;
            throw new IOException("Request withheld");
        };
    }

    @Test
    public void aDetailThatIsAnsweredIsAskedOnce() throws Exception {
        assertEquals("device 0", identity.ask(false, detail(0), failedSearch()));
        assertEquals(1, details);
        assertTrue(lines.isEmpty());
    }

    @Test
    public void aRefusedDeviceIsReplacedAndTheDetailAskedAgain() throws Exception {
        assertEquals("device 1", identity.ask(false, detail(1), failedSearch()));
        assertEquals(2, details);
        assertEquals(List.of("again=1 outcome=ok ms=0"), lines);
    }

    @Test
    public void afterThreeOthersADetailIsRefusedForGood() {
        AiDramaIdentity.Refused last = assertThrows(AiDramaIdentity.Refused.class, () -> identity.ask(false, detail(9), failedSearch()));
        assertEquals("the plugin's own words are kept for the log", EMPTY, last.getCause().getMessage());
        assertEquals(1 + AiDramaIdentity.TRIES, details);
        assertEquals(AiDramaIdentity.TRIES, device);
        assertEquals(List.of("again=3 outcome=refused ms=0"), lines);
    }

    @Test
    public void registeringIsHeldToAFewInAWhile() throws Exception {
        for (int i = 0; i < 9; i++) assertThrows(AiDramaIdentity.Refused.class, () -> identity.ask(false, detail(99), failedSearch()));
        assertEquals(AiDramaIdentity.LIMIT, device);
        assertEquals("again=0 outcome=limit ms=0", lines.get(lines.size() - 1));
        now += AiDramaIdentity.WINDOW_MS;
        assertEquals("device 7", identity.ask(false, detail(7), failedSearch()));
    }

    @Test
    public void theReminderLeavesHalfOfThemToTheUser() throws Exception {
        for (int i = 0; i < 9; i++) assertThrows(AiDramaIdentity.Refused.class, () -> identity.ask(true, detail(99), failedSearch()));
        assertEquals(AiDramaIdentity.LIMIT_BACKGROUND, device);
        assertEquals("device 5", identity.ask(false, detail(5), failedSearch()));
        assertThrows(AiDramaIdentity.Refused.class, () -> identity.ask(true, detail(99), failedSearch()));
        assertEquals(5, device);
    }

    @Test
    public void aRequestWithoutAnAnswerIsNoWordOnTheDevice() {
        // As WaitLimit hands on what the plugin has kept to itself.
        JSONException complaint = new JSONException(EMPTY);
        complaint.addSuppressed(new SocketTimeoutException("timeout"));
        assertSame(complaint, assertThrows(JSONException.class, () -> identity.ask(false, () -> { throw complaint; }, failedSearch())));
        assertFalse(AiDramaIdentity.isRefused(new RuntimeException("detail", complaint)));
        assertEquals(0, device);
        assertTrue(lines.isEmpty());
    }

    @Test
    public void whatElseFailsAfterwardsIsHandedOnAsItIs() {
        IOException away = new IOException("no network");
        assertSame(away, assertThrows(IOException.class, () -> identity.ask(false, () -> {
            if (device > 0) throw away;
            throw new JSONException(EMPTY);
        }, failedSearch())));
        assertEquals(List.of("again=1 outcome=other ms=0"), lines);
    }

    @Test
    public void anyOtherFailureIsTheSourcesOwn() {
        for (Exception error : List.of(new Exception("分集为空"), new IOException("Empty source response"), new JSONException("Unterminated object at character 12"),
                new JSONException("End of input at character 120 of {"), new InterruptedIOException("timeout"))) {
            assertSame(error, assertThrows(Exception.class, () -> identity.ask(false, () -> { throw error; }, failedSearch())));
        }
        assertEquals(0, device);
        assertTrue(lines.isEmpty());
    }

    @Test
    public void theComplaintIsFoundBeneathAnother() {
        assertTrue(AiDramaIdentity.isRefused(new RuntimeException("detail", new JSONException(EMPTY))));
        assertFalse(AiDramaIdentity.isRefused(new RuntimeException(EMPTY)));
        assertFalse(AiDramaIdentity.isRefused(null));
    }

    /** Runs it as a page's task, and says whether the task's thread still knows that it was called off. */
    private static boolean onAPage(Callable<Void> task) throws Exception {
        ExecutorService page = Executors.newSingleThreadExecutor();
        try {
            return page.submit(() -> {
                task.call();
                return Thread.currentThread().isInterrupted();
            }).get(5, TimeUnit.SECONDS);
        } finally {
            page.shutdownNow();
        }
    }

    @Test
    public void nothingIsRegisteredForAPageThatWasLeft() throws Exception {
        assertTrue(onAPage(() -> {
            Thread.currentThread().interrupt();
            assertThrows(JSONException.class, () -> identity.ask(false, detail(9), failedSearch()));
            return null;
        }));
        assertEquals(1, details);
        assertEquals(0, device);
    }

    @Test
    public void aPageLeftMeanwhileAsksNothingMore() throws Exception {
        assertTrue(onAPage(() -> {
            assertThrows(JSONException.class, () -> identity.ask(false, detail(9), () -> {
                device++;
                throw new InterruptedException();
            }));
            return null;
        }));
        assertEquals(1, details);
        assertEquals(1, device);
        assertEquals(List.of("again=0 outcome=left ms=0"), lines);
    }

    @Test
    public void aPluginThatHangsHoldsUpNoOtherDetail() throws Exception {
        CountDownLatch hanging = new CountDownLatch(1), over = new CountDownLatch(1);
        AiDramaIdentity shared = new AiDramaIdentity(() -> 0, line -> {});
        Callable<String> refused = () -> { throw new JSONException(EMPTY); };
        ExecutorService pages = Executors.newFixedThreadPool(2);
        try {
            pages.submit(() -> shared.ask(false, refused, () -> {
                hanging.countDown();
                return over.await(20, TimeUnit.SECONDS);
            }));
            assertTrue(hanging.await(5, TimeUnit.SECONDS));
            assertEquals("answered", "ok", shared.ask(false, () -> "ok", failedSearch()));
            // Refused as well, it waits for the change that is under way, until its page is left.
            CountDownLatch asked = new CountDownLatch(1), left = new CountDownLatch(1);
            Future<?> second = pages.submit(() -> {
                try {
                    shared.ask(false, () -> { asked.countDown(); throw new JSONException(EMPTY); }, failedSearch());
                } catch (Exception gone) {
                    left.countDown();
                }
            });
            assertTrue(asked.await(5, TimeUnit.SECONDS));
            second.cancel(true);
            assertTrue(left.await(5, TimeUnit.SECONDS));
            assertEquals(0, device);
        } finally {
            over.countDown();
            pages.shutdownNow();
        }
    }

    @Test
    public void twoDetailsRefusedForOneDeviceChangeItOnce() throws Exception {
        CountDownLatch bothAsked = new CountDownLatch(2);
        AtomicInteger current = new AtomicInteger(), registered = new AtomicInteger();
        Callable<String> detail = () -> {
            int mine = current.get();
            bothAsked.countDown();
            assertTrue(bothAsked.await(5, TimeUnit.SECONDS));
            if (mine == 0) throw new JSONException(EMPTY);
            return "ok";
        };
        Callable<String> search = () -> {
            registered.incrementAndGet();
            current.incrementAndGet();
            throw new IOException();
        };
        AiDramaIdentity shared = new AiDramaIdentity(() -> 0, line -> {});
        ExecutorService pages = Executors.newFixedThreadPool(2);
        try {
            Future<String> one = pages.submit(() -> shared.ask(false, detail, search)), two = pages.submit(() -> shared.ask(false, detail, search));
            assertEquals("ok", one.get(5, TimeUnit.SECONDS));
            assertEquals("ok", two.get(5, TimeUnit.SECONDS));
        } finally {
            pages.shutdownNow();
        }
        assertEquals(1, registered.get());
    }
}
