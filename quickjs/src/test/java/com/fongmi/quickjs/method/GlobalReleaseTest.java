package com.fongmi.quickjs.method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.whl.quickjs.wrapper.JSFunction;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A JS function held for a timer or a request is released on the JS thread only. QuickJS throws when a value is freed
 * on another thread, and from the timer's thread that exception ended the app (a Sony TV, 2026-12-12).
 */
public class GlobalReleaseTest {

    private ExecutorService js;
    private Thread jsThread;
    private Global global;

    @Before
    public void setUp() throws Exception {
        js = Executors.newSingleThreadExecutor();
        jsThread = js.submit(Thread::currentThread).get();
        global = Global.withoutContext(js);
    }

    @After
    public void tearDown() {
        js.shutdownNow();
    }

    @Test
    public void aTimerComingDueWhileTheSourceClosesIsReleasedOnTheJsThread() throws Exception {
        Held held = new Held();
        int id = js.submit(() -> global.setTimeout(held.function, 50)).get();
        assertTrue(id > 0);
        CountDownLatch starting = closeWhileBusy();

        Thread.sleep(400);
        assertEquals("released off the JS thread", Collections.emptyList(), held.released);

        starting.countDown();
        assertTrue(js.awaitTermination(5, TimeUnit.SECONDS));
        assertEquals(Collections.singletonList(jsThread), held.released);
        assertEquals(0, held.calls.get());
    }

    @Test
    public void aCallbackThatCannotBePostedWaitsForDestroy() throws Exception {
        Held held = new Held();
        CountDownLatch starting = closeWhileBusy();

        // This thread stands for OkHttp's, where a response arrives after the source began to close.
        assertFalse(global.postCallback(held.function, () -> fail("called after the source closed")));
        assertEquals("released off the JS thread", Collections.emptyList(), held.released);

        starting.countDown();
        assertTrue(js.awaitTermination(5, TimeUnit.SECONDS));
        assertEquals(Collections.singletonList(jsThread), held.released);
    }

    @Test
    public void aTimerThatFiresIsCalledAndReleasedOnce() throws Exception {
        Held held = new Held();
        js.submit(() -> global.setTimeout(held.function, 10)).get();
        for (int i = 0; i < 200 && held.released.isEmpty(); i++) Thread.sleep(10);
        js.submit(global::destroy).get();
        assertEquals(1, held.calls.get());
        assertEquals(Collections.singletonList(jsThread), held.released);
    }

    @Test
    public void afterDestroyNothingIsReleasedAnywhere() throws Exception {
        Held held = new Held();
        js.submit(global::destroy).get();
        assertFalse(global.postCallback(held.function, () -> fail("called after destroy")));
        js.submit(global::destroy).get();
        assertEquals(Collections.emptyList(), held.released);
    }

    /** What Spider.abortInitialization does while the JS thread is still inside a source's start-up. */
    private CountDownLatch closeWhileBusy() {
        CountDownLatch starting = new CountDownLatch(1);
        js.submit(() -> {
            starting.await();
            return null;
        });
        js.submit(global::destroy);
        js.shutdown();
        return starting;
    }

    /** A function that, like QuickJS's, may be released only on the thread of its context. */
    private final class Held implements InvocationHandler {

        private final List<Thread> released = new CopyOnWriteArrayList<>();
        private final AtomicInteger calls = new AtomicInteger();
        private final JSFunction function = (JSFunction) Proxy.newProxyInstance(JSFunction.class.getClassLoader(), new Class<?>[]{JSFunction.class}, this);

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            switch (method.getName()) {
                case "release":
                    released.add(Thread.currentThread());
                    if (Thread.currentThread() != jsThread) throw new IllegalStateException("Must be call same thread in QuickJSContext.create!");
                    return null;
                case "call":
                case "callVoid":
                    calls.incrementAndGet();
                    return null;
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                case "toString":
                    return "held function";
                default:
                    return null;
            }
        }
    }
}
