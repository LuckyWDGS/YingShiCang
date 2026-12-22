package com.fongmi.android.tv.dlna;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;
import org.jupnp.model.message.StreamRequestMessage;
import org.jupnp.model.message.StreamResponseMessage;
import org.jupnp.model.message.UpnpRequest;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPOutputStream;

/** What answers can be any device on the network: its answer has a size limit and leads nowhere else. */
public class OkHttpStreamClientTest {

    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final OkHttpStreamClient client = new OkHttpStreamClient(new OkHttpStreamClient.Configuration(threads));

    @After
    public void stop() {
        client.stop();
        threads.shutdownNow();
    }

    @Test
    public void answerIsReturnedAsItCame() throws Exception {
        try (Device device = new Device("Content-Type: text/xml\r\n", "<root>电视</root>".getBytes(StandardCharsets.UTF_8))) {
            StreamResponseMessage response = get(device);
            assertEquals(200, response.getOperation().getStatusCode());
            assertEquals("<root>电视</root>", response.getBodyString());
            assertTrue(device.asked.get(0), device.asked.get(0).startsWith("GET /description.xml HTTP/1.1\r\n"));
        }
    }

    @Test
    public void answerOverTheLimitIsDropped() throws Exception {
        try (Device within = new Device("", new byte[(int) OkHttpStreamClient.MAX_BODY]); Device over = new Device("", new byte[(int) OkHttpStreamClient.MAX_BODY + 1])) {
            assertNotNull(get(within));
            assertNull(get(over));
        }
    }

    @Test
    public void compressedAnswerIsCountedUnpacked() throws Exception {
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (OutputStream out = new GZIPOutputStream(packed)) {
            for (int i = 0; i < 64; i++) out.write(new byte[1024 * 1024]);
        }
        assertTrue(packed.size() < OkHttpStreamClient.MAX_BODY);
        try (Device device = new Device("Content-Encoding: gzip\r\n", packed.toByteArray())) {
            assertNull(get(device));
        }
    }

    @Test
    public void redirectIsNotFollowed() throws Exception {
        try (Device other = new Device("", new byte[0]); Device device = new Device("302 Found", "Location: " + other.uri() + "\r\n", new byte[0])) {
            assertEquals(302, get(device).getOperation().getStatusCode());
            assertEquals(1, device.asked.size());
            assertEquals(List.of(), other.asked);
        }
    }

    @Test
    public void requestOkHttpRefusesHasNoAnswer() throws Exception {
        try (Device device = new Device("", new byte[0])) {
            StreamRequestMessage request = new StreamRequestMessage(UpnpRequest.Method.GET, device.uri());
            request.getHeaders().add("X-Name", "客厅");
            assertNull(client.sendRequest(request));
            assertNull(client.sendRequest(new StreamRequestMessage(UpnpRequest.Method.GET, URI.create("rtsp://127.0.0.1/"))));
            assertEquals(List.of(), device.asked);
        }
    }

    private StreamResponseMessage get(Device device) throws InterruptedException {
        return client.sendRequest(new StreamRequestMessage(UpnpRequest.Method.GET, device.uri()));
    }

    /** Answers every request with the same bytes; the end of the connection is the end of the answer. */
    private static class Device implements Closeable {

        private final List<String> asked = new CopyOnWriteArrayList<>();
        private final ServerSocket server;

        Device(String headers, byte[] body) throws IOException {
            this("200 OK", headers, body);
        }

        Device(String status, String headers, byte[] body) throws IOException {
            server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
            Thread thread = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket socket = server.accept()) {
                        asked.add(head(socket.getInputStream()));
                        OutputStream out = socket.getOutputStream();
                        out.write(("HTTP/1.1 " + status + "\r\n" + headers + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        out.write(body);
                    } catch (IOException ignored) {
                    }
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        private static String head(InputStream in) throws IOException {
            StringBuilder head = new StringBuilder();
            int next;
            while (!head.toString().endsWith("\r\n\r\n") && (next = in.read()) != -1) head.append((char) next);
            return head.toString();
        }

        URI uri() {
            return URI.create("http://127.0.0.1:" + server.getLocalPort() + "/description.xml");
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }
}
