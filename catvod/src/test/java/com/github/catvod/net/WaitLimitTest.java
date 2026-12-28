package com.github.catvod.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class WaitLimitTest {

    /** A source's server: the first connections get no answer, the others "ok" to every question. */
    private static final class Server implements AutoCloseable {
        final ServerSocket socket = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        final AtomicInteger taken = new AtomicInteger();

        Server(int silent) throws IOException {
            Thread thread = new Thread(() -> {
                try {
                    while (true) {
                        Socket client = socket.accept();
                        if (taken.incrementAndGet() <= silent) continue;
                        client.getInputStream().read(new byte[4096]);
                        client.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".getBytes(StandardCharsets.US_ASCII));
                        client.close();
                    }
                } catch (IOException closed) {
                    // The test is over.
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        String url(String scheme) {
            return scheme + "://source.example:" + socket.getLocalPort() + "/";
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    /** Waits as long as the shared client does, unless it is told otherwise; every name leads to the test's server. */
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder().addInterceptor(new WaitLimit()).proxy(Proxy.NO_PROXY)
            .dns(host -> List.of(InetAddress.getByAddress(host, new byte[]{127, 0, 0, 1})))
            .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS).readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build();

    private static String ask(String url) throws IOException {
        try (Response response = CLIENT.newCall(new Request.Builder().url(url).build()).execute()) {
            return response.body().string();
        }
    }

    private static long millis(long since) {
        return (System.nanoTime() - since) / 1_000_000;
    }

    @Test
    public void aRequestWithoutAnAnswerIsGivenUpAndTheNextOneIsAnswered() throws Exception {
        try (Server server = new Server(1)) {
            long started = System.nanoTime();
            // As the plugin does it: asks again when the first request fails.
            assertEquals("ok", WaitLimit.within(300, () -> {
                try { return ask(server.url("http")); }
                catch (IOException first) { return ask(server.url("http")); }
            }));
            assertTrue(String.valueOf(millis(started)), millis(started) >= 300 && millis(started) < 5000);
            assertEquals(2, server.taken.get());
        }
    }

    @Test
    public void withheldRequestsFailWithoutLeaving() throws Exception {
        try (Server server = new Server(0)) {
            IOException told = assertThrows(IOException.class, () -> WaitLimit.withheld(() -> ask(server.url("http"))));
            assertEquals("Request withheld", told.getMessage());
            // Within a call that has a limit, as the plugin's calls have; the limit is back in force after it.
            assertEquals("ok", WaitLimit.within(5000, () -> {
                assertThrows(IOException.class, () -> WaitLimit.withheld(() -> ask(server.url("http"))));
                return ask(server.url("http"));
            }));
            assertEquals(1, server.taken.get());
            assertEquals("ok", ask(server.url("http")));
        }
    }

    @Test
    public void theHandshakeIsNotWaitedForAnyLonger() throws Exception {
        try (Server server = new Server(9)) {
            long started = System.nanoTime();
            assertThrows(SocketTimeoutException.class, () -> WaitLimit.within(300, () -> ask(server.url("https"))));
            assertTrue(String.valueOf(millis(started)), millis(started) < 5000);
        }
    }

    @Test
    public void whatThePluginKeptToItselfGoesWithItsOwnComplaint() throws Exception {
        try (Server server = new Server(1)) {
            Exception complaint = new Exception("empty");
            Exception thrown = assertThrows(Exception.class, () -> WaitLimit.within(300, () -> {
                try { ask(server.url("http")); } catch (IOException kept) { /* its own business */ }
                // Answered, and of no use without the first.
                ask(server.url("http"));
                throw complaint;
            }));
            assertSame(complaint, thrown);
            assertEquals(1, thrown.getSuppressed().length);
            assertTrue(thrown.getSuppressed()[0] instanceof SocketTimeoutException);
        }
    }

    @Test
    public void aComplaintWithEveryRequestAnsweredIsLeftAlone() throws Exception {
        try (Server server = new Server(0)) {
            Exception thrown = assertThrows(Exception.class, () -> WaitLimit.within(300, () -> { throw new Exception(ask(server.url("http"))); }));
            assertEquals("ok", thrown.getMessage());
            assertEquals(0, thrown.getSuppressed().length);
        }
    }

    @Test
    public void onlyTheOperationsOwnThreadAndTimeAreLimited() throws Exception {
        try (Server server = new Server(9)) {
            int[] seen = new int[3];
            OkHttpClient client = CLIENT.newBuilder().addInterceptor(chain -> {
                seen[seen[2]] = chain.readTimeoutMillis();
                throw new IOException("far enough");
            }).build();
            Runnable ask = () -> assertThrows(IOException.class, () -> client.newCall(new Request.Builder().url(server.url("http")).build()).execute());
            WaitLimit.within(300, () -> {
                ask.run();
                Thread other = new Thread(() -> { seen[2] = 1; ask.run(); });
                other.start();
                other.join();
                return null;
            });
            assertEquals(300, seen[0]);
            assertEquals(30_000, seen[1]);
            // Over: the thread goes on to something else, and waits as before.
            seen[2] = 0;
            ask.run();
            assertEquals(30_000, seen[0]);
            // An outer limit is back once an inner one is over, and no limit makes a wait longer.
            WaitLimit.within(700, () -> {
                WaitLimit.within(60_000, () -> { ask.run(); return null; });
                assertEquals(30_000, seen[0]);
                ask.run();
                return null;
            });
            assertEquals(700, seen[0]);
        }
    }

    @Test
    public void aPluginsOwnLocalServerIsWaitedForAsBefore() throws Exception {
        int[] seen = new int[1];
        OkHttpClient client = CLIENT.newBuilder().addInterceptor(chain -> { seen[0] = chain.readTimeoutMillis(); throw new IOException("far enough"); }).build();
        assertThrows(IOException.class, () -> WaitLimit.within(300, () -> client.newCall(new Request.Builder().url("http://127.0.0.1:6677/").build()).execute()));
        assertEquals(30_000, seen[0]);
    }
}
