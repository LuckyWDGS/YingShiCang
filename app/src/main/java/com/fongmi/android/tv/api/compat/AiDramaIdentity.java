package com.fongmi.android.tv.api.compat;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * The device the 短剧漫剧 plugin has registered at its server, which every request carries. The server takes some of them
 * for its lists and searches only: a detail then gets an empty answer (200, no body), for every title, after a restart of
 * the app as well, until the plugin registers another device. It does that by itself when a search fails, not when a detail
 * does (LDPlayer with the real plugin, 2026-12-28; logs of five devices since 2026-12-25). So after an empty answer it is
 * given a failed search, one that never leaves the app, and the detail is asked again.
 *
 * Of some 40 devices registered on LDPlayer four were refused, of four on a phone two: the next one is likely to do. Held
 * to a few in a while all the same, for a server that answers nobody.
 */
public final class AiDramaIdentity {

    /** Refused with every device tried: to ask once more is of no use now. */
    public static final class Refused extends IOException {
        Refused(Exception answer) {
            super("Empty answer for this device", answer);
        }
    }

    static final int TRIES = 3;
    static final int LIMIT = 6;
    // The reminder's part of them: it finds a refused device before the user does, and leaves enough for the user.
    static final int LIMIT_BACKGROUND = LIMIT / 2;
    static final long WINDOW_MS = TimeUnit.MINUTES.toMillis(10);
    private static final long WAIT_MS = 10_000;

    private final LongSupplier clock;
    private final Consumer<String> log;
    // Held while the plugin is given its failed search, for which it may have to finish something else first.
    private final ReentrantLock renewing = new ReentrantLock();
    private final Deque<Long> renewed = new ArrayDeque<>();
    private volatile long generation;

    /** clock: milliseconds that only go up. log: a line for the diagnostic log. */
    public AiDramaIdentity(LongSupplier clock, Consumer<String> log) {
        this.clock = clock;
        this.log = log;
    }

    /** Asks for a detail; refused for its device, it is asked again with another one, three times at most. background: nobody waits for it. */
    public <T> T ask(boolean background, Callable<T> detail, Callable<?> failedSearch) throws Exception {
        long started = clock.getAsLong();
        for (int again = 0; ; again++) {
            long asked = generation;
            try {
                T result = detail.call();
                if (again > 0) say(again, "ok", started);
                return result;
            } catch (Exception error) {
                boolean refused = isRefused(error);
                if (!refused && again == 0) throw error;
                String end = !refused ? "other" : again == TRIES ? "refused" : renew(asked, background ? LIMIT_BACKGROUND : LIMIT, failedSearch);
                if (end == null) continue;
                say(again, end, started);
                throw !refused || "left".equals(end) ? error : new Refused(error);
            }
        }
    }

    /**
     * Null when the detail can be asked again. Two details refused for one device change it once. The wait for another one's
     * change has an end and can be interrupted: a plugin that hangs holds up nobody else.
     */
    private String renew(long asked, int limit, Callable<?> failedSearch) {
        try {
            if (Thread.currentThread().isInterrupted()) return "left";
            if (!renewing.tryLock(WAIT_MS, TimeUnit.MILLISECONDS)) return "busy";
        } catch (InterruptedException left) {
            Thread.currentThread().interrupt();
            return "left";
        }
        try {
            if (asked != generation) return null;
            long now = clock.getAsLong();
            while (!renewed.isEmpty() && now - renewed.peekFirst() >= WINDOW_MS) renewed.removeFirst();
            if (renewed.size() >= limit) return "limit";
            renewed.addLast(now);
            try {
                failedSearch.call();
            } catch (InterruptedException left) {
                Thread.currentThread().interrupt();
            } catch (Exception wanted) {
                // It is there to fail.
            }
            generation = asked + 1;
            return Thread.currentThread().isInterrupted() ? "left" : null;
        } finally {
            renewing.unlock();
        }
    }

    /**
     * The plugin reads the answer as JSON and complains that there is nothing in it. It can say the same of a request that
     * got no answer at all, which is then among the suppressed ones (WaitLimit): that is no word on its device.
     */
    static boolean isRefused(Throwable error) {
        boolean empty = false;
        for (int depth = 0; error != null && depth < 8; depth++, error = error.getCause()) {
            for (Throwable kept : error.getSuppressed()) if (kept instanceof IOException) return false;
            String message = error.getMessage();
            if ("JSONException".equals(error.getClass().getSimpleName()) && message != null && message.startsWith("End of input at character 0 ")) empty = true;
        }
        return empty;
    }

    private void say(int again, String outcome, long started) {
        log.accept("again=" + again + " outcome=" + outcome + " ms=" + (clock.getAsLong() - started));
    }
}
