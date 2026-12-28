package com.fongmi.android.tv.diagnostics;

import android.os.Debug;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.utils.BackgroundThreads;

import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Looks at {@link NativeState} after a plugin was called or a page came up, and leaves what it saw on the crash trail: a
 * crash without a record runs no code of ours, so it has to be there before. On a thread of its own, one look at a time,
 * with a pause in between: during a search something is called all the time.
 */
final class NativeWatch {

    // Soon after what set it off, since a plugin may end the process a second later; then a pause of 3 s, longer where a
    // look takes the processor longer (fifty times that), but never over 5 s: what is loaded meanwhile is not told.
    private static final long SOON_MS = 300, PAUSE_MS = 3_000, LONGEST_PAUSE_MS = 5_000, SHARE = 50;
    // Libraries that come later, from a thread a plugin left running: one more look once something had changed.
    private static final long AGAIN_MS = 10_000;
    /** native_state lines, each twice as long after the last: processes that did not crash are the other half of a comparison. */
    private static final int LINES = 8;
    private static final long FIRST_LINE_MS = 30_000;

    private static final AtomicBoolean WAITING = new AtomicBoolean(), PACKAGE = new AtomicBoolean();
    private static volatile ScheduledThreadPoolExecutor looks;
    private static volatile long notBefore;
    // The looking thread's own.
    private static String seen = "", written = "";
    private static long writtenAt;
    private static int lines;
    private static boolean again;

    private NativeWatch() {
    }

    /** The main process only, once the crash trail is there. */
    static synchronized void start() {
        if (looks != null) return;
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, BackgroundThreads.factory("native-state"));
        executor.setKeepAliveTime(30, TimeUnit.SECONDS);
        executor.allowCoreThreadTimeOut(true);
        notBefore = now();
        looks = executor;
    }

    /** Something ran that may have brought a library or set a handler. Cheap: called for every plugin call. */
    static void touched() {
        if (looks == null || !WAITING.compareAndSet(false, true)) return;
        schedule(NativeWatch::asked, Math.max(SOON_MS, notBefore - now()));
    }

    /**
     * A plugin package starts up, or has: its native library comes now, and the pause after the look at the start of the
     * app would last until the package's first classes are made. Once per package file, a burst of them one look.
     */
    static void packageStarts() {
        if (looks == null || !PACKAGE.compareAndSet(false, true)) return;
        schedule(() -> {
            PACKAGE.set(false);
            look();
        }, SOON_MS);
    }

    private static void schedule(Runnable look, long delay) {
        ScheduledThreadPoolExecutor executor = looks;
        if (executor == null) return;
        try {
            executor.schedule(look, delay, TimeUnit.MILLISECONDS);
        } catch (RuntimeException | OutOfMemoryError noThread) {
            // No room for one thread more. The look stays in the queue, and one would be added with every call: none any
            // more in this process, and what was seen last stays on the trail with its age.
            looks = null;
            executor.shutdownNow();
        }
    }

    private static long now() {
        return System.nanoTime() / 1_000_000;
    }

    private static void asked() {
        long wait = notBefore - now();
        // Asked for while a look was under way: the pause after that one counts as well.
        if (wait > 0) {
            schedule(NativeWatch::asked, wait);
            return;
        }
        // What is called from here on asks for another look.
        WAITING.set(false);
        look();
    }

    private static void look() {
        long at = System.currentTimeMillis(), processor = Debug.threadCpuTimeNanos();
        try {
            String state = NativeState.read();
            if (state.isEmpty()) return;
            CrashTrail.nativeState(state, at);
            tell(state, now());
            boolean changed = !same(state, seen);
            seen = state;
            if (!changed || again) return;
            // Beside those asked for: it must not keep them waiting.
            again = true;
            schedule(() -> {
                again = false;
                look();
            }, AGAIN_MS);
        } catch (Throwable ignored) {
            // Diagnostics only.
        } finally {
            // The processor's time: on a busy TV most of a look is waiting for its turn.
            notBefore = now() + Math.min(LONGEST_PAUSE_MS, Math.max(PAUSE_MS, (Debug.threadCpuTimeNanos() - processor) / 1_000_000 * SHARE));
        }
    }

    private static void tell(String state, long now) {
        if (lines >= LINES || same(state, written) || lines > 0 && now - writtenAt < FIRST_LINE_MS << lines - 1) return;
        lines++;
        writtenAt = now;
        written = state;
        DiagnosticLog.write(App.get(), "native_state", state);
    }

    /** The same handlers and libraries. The code without a file and the threads that block a signal come and go by themselves. */
    static boolean same(String state, String other) {
        return state.replaceAll(" (anon|blocked)=\\S*", "").equals(other.replaceAll(" (anon|blocked)=\\S*", ""));
    }
}
