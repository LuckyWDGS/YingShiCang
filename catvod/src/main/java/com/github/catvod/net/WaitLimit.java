package com.github.catvod.net;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

import okhttp3.Interceptor;
import okhttp3.Response;

/**
 * How long the requests that one operation makes on its own thread may go without an answer. Source plugins ask through
 * the shared client, whose 30 seconds suit a slow site. A plugin that puts everything it does behind one request is held
 * for all of them when that request gets no answer, although the same request made again may be answered at once.
 */
public final class WaitLimit implements Interceptor {

    private static final ThreadLocal<Scope> SCOPE = new ThreadLocal<>();

    private static final class Scope {
        final int millis;
        final boolean withheld;
        IOException unanswered;

        Scope(int millis, boolean withheld) {
            this.millis = millis;
            this.withheld = withheld;
        }
    }

    /**
     * Runs the operation; each of its requests gives up after millis without a connection, or without an answer once it
     * has one. When the operation fails, the last request that failed goes with its exception as a suppressed one: a
     * plugin may keep that to itself and complain of an empty answer instead.
     */
    public static <T> T within(int millis, Callable<T> operation) throws Exception {
        return run(new Scope(millis, false), operation);
    }

    /** Runs the operation with every request it makes failing at once: none leaves the app. */
    public static <T> T withheld(Callable<T> operation) throws Exception {
        return run(new Scope(0, true), operation);
    }

    private static <T> T run(Scope scope, Callable<T> operation) throws Exception {
        Scope before = SCOPE.get();
        SCOPE.set(scope);
        try {
            return operation.call();
        } catch (Exception error) {
            if (scope.unanswered != null && scope.unanswered != error) error.addSuppressed(scope.unanswered);
            throw error;
        } finally {
            if (before == null) SCOPE.remove();
            else SCOPE.set(before);
        }
    }

    @NonNull
    @Override
    public Response intercept(@NonNull Chain chain) throws IOException {
        Scope scope = SCOPE.get();
        // A plugin's own local server answers only once what is behind it has.
        if (scope == null || OkHttp.isLocal(chain.request().url().host())) return chain.proceed(chain.request());
        if (scope.withheld) throw new IOException("Request withheld");
        try {
            return chain.withConnectTimeout(lower(chain.connectTimeoutMillis(), scope.millis), TimeUnit.MILLISECONDS)
                    .withReadTimeout(lower(chain.readTimeoutMillis(), scope.millis), TimeUnit.MILLISECONDS)
                    .withWriteTimeout(lower(chain.writeTimeoutMillis(), scope.millis), TimeUnit.MILLISECONDS)
                    .proceed(chain.request());
        } catch (IOException unanswered) {
            scope.unanswered = unanswered;
            throw unanswered;
        }
    }

    /** Zero is OkHttp's word for no limit. */
    private static int lower(int current, int limit) {
        return current == 0 ? limit : Math.min(current, limit);
    }
}
