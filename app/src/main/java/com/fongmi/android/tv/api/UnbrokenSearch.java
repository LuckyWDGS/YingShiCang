package com.fongmi.android.tv.api;

import java.io.InterruptedIOException;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * A plugin's search that goes on when nobody waits for it any more. The 短剧漫剧 plugin takes one that is broken off for a
 * failure and throws the device away it has registered (AiDramaIdentity); a page left within two seconds broke one off
 * each time. The search runs on a thread of its own, which is not interrupted; one that has not begun yet is dropped.
 */
final class UnbrokenSearch {

    private static final long LOOK_MS = 50;

    private UnbrokenSearch() {
    }

    static <T> T call(ExecutorService worker, SearchRequestScope scope, Callable<T> search) throws Exception {
        scope.checkCancellation();
        Future<T> future = worker.submit(() -> {
            if (isOver(scope)) throw late();
            return search.call();
        });
        try {
            while (true) {
                try {
                    return future.get(LOOK_MS, TimeUnit.MILLISECONDS);
                } catch (TimeoutException running) {
                    if (isOver(scope)) throw late();
                }
            }
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Exception cause) throw cause;
            if (failed.getCause() instanceof Error cause) throw cause;
            throw failed;
        } catch (InterruptedException left) {
            Thread.currentThread().interrupt();
            InterruptedIOException cancelled = new InterruptedIOException("Search cancelled");
            cancelled.initCause(left);
            throw cancelled;
        } finally {
            future.cancel(false);
        }
    }

    /** As its callers know it from any search that hangs. */
    private static TimeoutException late() {
        return new TimeoutException("Search deadline exceeded");
    }

    /** Out of time; called off, the scope says so itself. */
    private static boolean isOver(SearchRequestScope scope) throws InterruptedIOException {
        scope.checkCancellation();
        try {
            scope.remainingMillis();
            return false;
        } catch (InterruptedIOException over) {
            scope.checkCancellation();
            return true;
        }
    }
}
