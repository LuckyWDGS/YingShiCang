package com.fongmi.android.tv.dlna;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;
import org.jupnp.model.message.StreamRequestMessage;
import org.jupnp.model.message.StreamResponseMessage;
import org.jupnp.model.message.UpnpMessage;
import org.jupnp.model.message.UpnpRequest;
import org.jupnp.model.message.UpnpResponse;
import org.jupnp.protocol.ProtocolFactory;
import org.jupnp.protocol.ReceivingSync;
import org.jupnp.transport.Router;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/** Any device on the network can connect: what it sends has limits, and nothing it sends ends the server. */
public class SocketHttpStreamServerTest {

    private static final String OK = "HTTP/1.1 200 OK\r\n";

    private final List<StreamRequestMessage> asked = new CopyOnWriteArrayList<>();
    private volatile Supplier<StreamResponseMessage> answer = () -> new StreamResponseMessage("done");
    private SocketHttpStreamServer server;
    private Thread loop;

    @After
    public void stop() {
        if (server != null) server.stop();
    }

    @Test
    public void commandReachesTheProtocolAndItsAnswerGoesBack() throws Exception {
        start(10_000);
        String body = "<s:Envelope>播放</s:Envelope>";
        String reply = send("POST /upnp/control HTTP/1.1\r\nHOST: 127.0.0.1\r\nsoapaction: \"urn:x#Play\"\r\nContent-Type: text/xml; charset=\"utf-8\"\r\nCONTENT-LENGTH: " + body.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + body);
        assertTrue(reply, reply.startsWith(OK));
        assertTrue(reply, reply.endsWith("Content-Length: 4\r\n\r\ndone"));
        StreamRequestMessage request = asked.get(0);
        assertEquals(UpnpRequest.Method.POST, request.getOperation().getMethod());
        assertEquals("/upnp/control", request.getUri().toString());
        assertEquals("\"urn:x#Play\"", request.getHeaders().getFirstHeader("SOAPACTION"));
        assertEquals(body, request.getBodyString());
        assertTrue(request.getConnection().getRemoteAddress().isLoopbackAddress());
    }

    /** Most of a long command is its metadata: three bytes a character in Chinese, and more than one read. */
    @Test
    public void longMetadataIsReadWhole() throws Exception {
        start(10_000);
        String body = "<s:Envelope>" + "片".repeat(20_000) + "</s:Envelope>";
        String reply = send("POST /upnp/control HTTP/1.1\r\nContent-Type: text/xml; charset=\"utf-8\"\r\nContent-Length: " + body.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + body);
        assertTrue(reply, reply.startsWith(OK));
        assertEquals(body, asked.get(0).getBodyString());
    }

    @Test
    public void binaryBodyStaysAsItCame() throws Exception {
        start(10_000);
        assertTrue(send("POST / HTTP/1.1\r\nContent-Type: application/octet-stream\r\nContent-Length: 3\r\n\r\n\u0001\u0002\u0003").startsWith(OK));
        assertEquals(UpnpMessage.BodyType.BYTES, asked.get(0).getBodyType());
        assertArrayEquals(new byte[]{1, 2, 3}, asked.get(0).getBodyBytes());
    }

    @Test
    public void noAnswerIsNotFound() throws Exception {
        start(10_000);
        answer = () -> null;
        assertEquals("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n", send("GET /nothing HTTP/1.1\r\n\r\n"));
    }

    @Test
    public void bodyIsRefusedByTheLengthItNames() throws Exception {
        start(10_000);
        for (String length : new String[]{String.valueOf(SocketHttpStreamServer.MAX_BODY + 1), "2147483647", "9999999999999"}) {
            assertTrue(length, post(length, "").startsWith("HTTP/1.1 413 "));
        }
        for (String length : new String[]{"-1", "abc", "", "99999999999999999999999"}) {
            assertTrue(length, post(length, "").startsWith("HTTP/1.1 400 "));
        }
        assertTrue(asked.isEmpty());
        assertTrue(post(String.valueOf(SocketHttpStreamServer.MAX_BODY), "x".repeat(SocketHttpStreamServer.MAX_BODY)).startsWith(OK));
        assertEquals(SocketHttpStreamServer.MAX_BODY, asked.get(0).getBodyString().length());
    }

    @Test
    public void headWithoutEndIsCutOff() throws Exception {
        start(10_000);
        assertRefused("GET /" + "a".repeat(4 * SocketHttpStreamServer.MAX_HEAD));
        assertRefused("GET / HTTP/1.1\r\nX: " + "a".repeat(4 * SocketHttpStreamServer.MAX_HEAD));
        assertRefused("GET / HTTP/1.1\r\n" + "a: b\r\n".repeat(SocketHttpStreamServer.MAX_HEAD));
        assertRefused("nonsense\r\n\r\n");
        assertRefused("GET http://[bad HTTP/1.1\r\n\r\n");
        assertTrue(asked.isEmpty());
        assertTrue(send("GET / HTTP/1.1\r\n\r\n").startsWith(OK));
    }

    /** One byte now and then keeps a timeout for each read from ever ending; the limit is for the whole request. */
    @Test(timeout = 20_000)
    public void slowRequestEndsAtTheTimeLimit() throws Exception {
        start(1_000);
        long start = System.nanoTime();
        try (Socket slow = connect()) {
            assertTrue(send("GET / HTTP/1.1\r\n\r\n").startsWith(OK));
            boolean open = true;
            while (open) {
                try {
                    slow.getOutputStream().write('a');
                    Thread.sleep(100);
                } catch (SocketException closed) {
                    open = false;
                }
            }
        }
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertTrue("closed after " + ms + " ms", ms >= 900 && ms < 5_000);
    }

    @Test(timeout = 20_000)
    public void answerNobodyReadsEndsAtTheTimeLimit() throws Exception {
        start(1_000);
        byte[] large = new byte[32 * 1024 * 1024];
        answer = () -> new StreamResponseMessage(large);
        List<Socket> silent = new ArrayList<>();
        try {
            for (int i = 0; i < SocketHttpStreamServer.SERVED; i++) {
                Socket socket = connect();
                silent.add(socket);
                socket.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            }
            while (asked.size() < SocketHttpStreamServer.SERVED) Thread.sleep(10);
            answer = () -> new StreamResponseMessage("done");
            assertTrue(send("GET / HTTP/1.1\r\n\r\n").startsWith(OK));
        } finally {
            for (Socket socket : silent) socket.close();
        }
    }

    @Test(timeout = 20_000)
    public void connectionsOverTheLimitAreClosedAndLaterOnesServed() throws Exception {
        start(10_000);
        List<Socket> silent = new ArrayList<>();
        try {
            for (int i = 0; i < SocketHttpStreamServer.SERVED + SocketHttpStreamServer.WAITING; i++) silent.add(connect());
            assertEquals("", send("GET / HTTP/1.1\r\n\r\n"));
            assertTrue(asked.isEmpty());
        } finally {
            for (Socket socket : silent) socket.close();
        }
        String reply;
        while ((reply = send("GET / HTTP/1.1\r\n\r\n")).isEmpty()) Thread.sleep(10);
        assertTrue(reply, reply.startsWith(OK));
    }

    /** Three times as many as are served at once: they end together, not a third of them after another. */
    @Test(timeout = 20_000)
    public void silentConnectionsHoldACommandUpForOneTimeLimitOnly() throws Exception {
        start(2_000);
        List<Socket> silent = new ArrayList<>();
        long start = System.nanoTime();
        try {
            for (int i = 0; i < 3 * SocketHttpStreamServer.SERVED; i++) silent.add(connect());
            Thread.sleep(1_000);
            assertTrue(send("GET / HTTP/1.1\r\n\r\n").startsWith(OK));
        } finally {
            for (Socket socket : silent) socket.close();
        }
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertTrue("answered after " + ms + " ms", ms < 3_500);
    }

    @Test
    public void errorsWhileServingEndOnlyTheirConnection() throws Exception {
        List<Throwable> uncaught = new CopyOnWriteArrayList<>();
        Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> uncaught.add(error));
        try {
            start(10_000);
            for (Supplier<StreamResponseMessage> failure : List.<Supplier<StreamResponseMessage>>of(
                    () -> { throw new OutOfMemoryError("test"); },
                    () -> { throw new StackOverflowError("test"); },
                    () -> { throw new IllegalStateException("test"); })) {
                answer = failure;
                assertEquals("", send("GET / HTTP/1.1\r\n\r\n"));
            }
            answer = () -> new StreamResponseMessage(UpnpResponse.Status.OK);
            assertTrue(send("GET / HTTP/1.1\r\n\r\n").startsWith(OK));
            assertEquals(List.of(), uncaught);
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before);
        }
    }

    /** What Android does to it when the network goes, if only for a second. */
    @Test(timeout = 20_000)
    public void listensAgainOnItsPortWhenItsSocketWasEnded() throws Exception {
        start(10_000);
        int port = server.getPort();
        Field socket = SocketHttpStreamServer.class.getDeclaredField("serverSocket");
        socket.setAccessible(true);
        ((ServerSocket) socket.get(server)).close();
        assertEquals("", send("GET / HTTP/1.1\r\n\r\n"));
        String reply;
        while ((reply = send("GET / HTTP/1.1\r\n\r\n")).isEmpty()) Thread.sleep(50);
        assertTrue(reply, reply.startsWith(OK));
        assertEquals(port, server.getPort());
        server.stop();
        loop.join(5_000);
        assertFalse(loop.isAlive());
        assertEquals("", send("GET / HTTP/1.1\r\n\r\n"));
    }

    @Test
    public void stopEndsTheLoopAndClosesThePort() throws Exception {
        start(10_000);
        server.stop();
        loop.join(5_000);
        assertFalse(loop.isAlive());
        assertEquals("", send("GET / HTTP/1.1\r\n\r\n"));
    }

    private void start(int timeoutMs) {
        server = new SocketHttpStreamServer(new SocketHttpStreamServer.Configuration(0), timeoutMs);
        server.init(InetAddress.getLoopbackAddress(), router());
        loop = new Thread(server);
        loop.setDaemon(true);
        loop.start();
    }

    private Router router() {
        ProtocolFactory protocols = only(ProtocolFactory.class, "createReceivingSync", args -> new ReceivingSync<>(null, (StreamRequestMessage) args[0]) {
            @Override
            protected StreamResponseMessage executeSync() {
                asked.add(getInputMessage());
                return answer.get();
            }
        });
        return only(Router.class, "getProtocolFactory", args -> protocols);
    }

    private interface Call {
        Object with(Object[] args);
    }

    private static <T> T only(Class<T> type, String name, Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
            if (method.getName().equals(name)) return call.with(args);
            throw new AssertionError(method);
        }));
    }

    private Socket connect() throws IOException {
        Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.getPort());
        socket.setSoTimeout(15_000);
        return socket;
    }

    private String post(String length, String body) throws IOException {
        return send("POST / HTTP/1.1\r\nContent-Length: " + length + "\r\n\r\n" + body);
    }

    /** Refused with 400, or closed before that could be read: the server does not wait for the rest. */
    private void assertRefused(String request) throws IOException {
        String reply = send(request);
        assertTrue(reply, reply.isEmpty() || reply.startsWith("HTTP/1.1 400 "));
    }

    /** All the server sends before it closes; empty when it closes without a word. */
    private String send(String request) throws IOException {
        try (Socket socket = connect(); InputStream in = socket.getInputStream()) {
            socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (SocketException closed) {
            return "";
        }
    }
}
