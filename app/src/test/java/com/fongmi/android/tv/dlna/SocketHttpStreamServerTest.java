package com.fongmi.android.tv.dlna;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.jupnp.model.message.StreamRequestMessage;
import org.jupnp.protocol.ProtocolCreationException;
import org.jupnp.protocol.ProtocolFactory;
import org.jupnp.transport.Router;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** The cast receiver listens on the LAN whenever Home runs: no request may make it hold more than its bounds. */
public class SocketHttpStreamServerTest {

    // What reached the UPnP stack. It has no protocol for these requests here, which it answers with 501.
    private final BlockingQueue<StreamRequestMessage> received = new LinkedBlockingQueue<>();
    private final BlockingQueue<Throwable> died = new LinkedBlockingQueue<>();
    private SocketHttpStreamServer server;

    @Before
    public void start() throws Exception {
        ProtocolFactory factory = proxy(ProtocolFactory.class, (self, method, args) -> {
            if (!method.getName().equals("createReceivingSync")) return null;
            received.add((StreamRequestMessage) args[0]);
            throw new ProtocolCreationException("none in this test");
        });
        Router router = proxy(Router.class, (self, method, args) -> {
            if (method.getName().equals("getProtocolFactory")) return factory;
            if (method.getName().equals("received")) run((Runnable) args[0]);
            return null;
        });
        server = new SocketHttpStreamServer(new SocketHttpStreamServer.Configuration(0));
        server.init(InetAddress.getLoopbackAddress(), router);
        run(server);
    }

    @After
    public void stop() {
        server.stop();
        assertNull(died.peek());
    }

    @Test
    public void anActionWithLongMetadataIsReadWhole() throws Exception {
        String body = "<s:Envelope>" + "片".repeat(100_000) + "</s:Envelope>";
        assertEquals("HTTP/1.1 501 Not Implemented", ask(head(body.getBytes(StandardCharsets.UTF_8).length), body));
        assertEquals(body, received.poll(5, TimeUnit.SECONDS).getBodyString());
    }

    /** 2 GB announced: the array alone ended the app with an OutOfMemoryError. */
    @Test
    public void aBodyOverTheBoundIsRefusedAndTheNextRequestIsAnswered() throws Exception {
        assertEquals("HTTP/1.1 413 Payload Too Large", ask(head(Integer.MAX_VALUE), ""));
        assertEquals("HTTP/1.1 413 Payload Too Large", ask(head(SocketHttpStreamServer.MAX_BODY + 1), ""));
        assertTrue(received.isEmpty());
        assertEquals("HTTP/1.1 501 Not Implemented", ask(head(2), "ok"));
    }

    @Test
    public void headersWithoutAnEndAreRefused() throws Exception {
        String start = "POST /";
        assertEquals("HTTP/1.1 413 Payload Too Large", ask(start + "a".repeat(SocketHttpStreamServer.MAX_HEAD + 1 - start.length()), ""));
        assertTrue(received.isEmpty());
    }

    private static String head(int length) {
        return "POST /upnp/control/AVTransport HTTP/1.1\r\nContent-Type: text/xml; charset=\"utf-8\"\r\nContent-Length: " + length + "\r\n\r\n";
    }

    /** The answer's status line. */
    private String ask(String head, String body) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.getPort())) {
            socket.setSoTimeout(10_000);
            OutputStream out = socket.getOutputStream();
            out.write((head + body).getBytes(StandardCharsets.UTF_8));
            out.flush();
            return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)).readLine();
        }
    }

    private void run(Runnable task) {
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        thread.setUncaughtExceptionHandler((dead, error) -> died.add(error));
        thread.start();
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
