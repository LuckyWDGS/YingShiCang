package com.fongmi.android.tv.dlna;

import org.jupnp.DefaultUpnpServiceConfiguration.JUPnPThreadFactory;
import org.jupnp.model.message.Connection;
import org.jupnp.model.message.StreamRequestMessage;
import org.jupnp.model.message.StreamResponseMessage;
import org.jupnp.model.message.UpnpHeaders;
import org.jupnp.model.message.UpnpMessage;
import org.jupnp.model.message.UpnpRequest;
import org.jupnp.model.message.UpnpResponse;
import org.jupnp.protocol.ProtocolFactory;
import org.jupnp.transport.Router;
import org.jupnp.transport.spi.InitializationException;
import org.jupnp.transport.spi.StreamServer;
import org.jupnp.transport.spi.StreamServerConfiguration;
import org.jupnp.transport.spi.UpnpStream;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import okio.BufferedSink;
import okio.BufferedSource;
import okio.Okio;

/**
 * The HTTP server other devices ask for the description and send their casting commands and events to. Any device on
 * the network can connect, so a request has a size limit, a connection a time limit, and only so many are served at
 * once. jUPnP leaves these to the server: its own (Jetty, not in the app) have them.
 * <p>
 * Connections run on threads of their own, not on the ones jUPnP's router would give them: those also do discovery, and
 * a few devices that send nothing would stop it.
 */
public class SocketHttpStreamServer implements StreamServer<SocketHttpStreamServer.Configuration> {

    /** The request line and all headers together. */
    static final int MAX_HEAD = 16 * 1024;
    /**
     * A command or an event is a few KB. The TV hands a command's metadata on to its casting page through Android, which
     * ends the app over about 500 KB: two bytes a character, and the request headers in it once more (130 KB did it).
     */
    static final int MAX_BODY = 64 * 1024;
    /** Connections served at once, and waiting for that; the ones after them are closed. */
    static final int SERVED = 8;
    static final int WAITING = 64;
    /** For a whole request to arrive, its wait for a thread included, and again for its answer to leave. */
    private static final int TIMEOUT_MS = 15_000;
    private static final int RETRY_MS = 1_000;

    private final Configuration configuration;
    private final ThreadPoolExecutor threads;
    private final int timeoutMs;
    private volatile ServerSocket serverSocket;
    private volatile InetSocketAddress address;
    private volatile boolean stopped;
    private Router router;

    public SocketHttpStreamServer(Configuration configuration) {
        this(configuration, TIMEOUT_MS);
    }

    SocketHttpStreamServer(Configuration configuration, int timeoutMs) {
        this.configuration = configuration;
        this.timeoutMs = timeoutMs;
        this.threads = new ThreadPoolExecutor(SERVED, SERVED, 10, TimeUnit.SECONDS, new ArrayBlockingQueue<>(WAITING), new JUPnPThreadFactory("jupnp-http-"));
        this.threads.allowCoreThreadTimeOut(true);
    }

    private static void close(Closeable closeable) {
        try {
            if (closeable != null) closeable.close();
        } catch (IOException ignored) {
        }
    }

    @Override
    public Configuration getConfiguration() {
        return configuration;
    }

    @Override
    public void init(InetAddress bindAddress, Router router) throws InitializationException {
        this.router = router;
        this.address = new InetSocketAddress(bindAddress, configuration.getListenPort());
        try {
            listen();
        } catch (IOException e) {
            throw new InitializationException("Could not bind HTTP server socket on " + bindAddress, e);
        }
    }

    /** Again on the port it had, when it had one: other devices have been told it. */
    private synchronized void listen() throws IOException {
        if (stopped) return;
        ServerSocket socket = new ServerSocket();
        try {
            socket.setReuseAddress(true);
            socket.bind(address, 50);
        } catch (IOException e) {
            close(socket);
            throw e;
        }
        address = new InetSocketAddress(address.getAddress(), socket.getLocalPort());
        serverSocket = socket;
    }

    @Override
    public int getPort() {
        return serverSocket != null ? address.getPort() : -1;
    }

    @Override
    public synchronized void stop() {
        stopped = true;
        close(serverSocket);
        threads.shutdown();
    }

    @Override
    public void run() {
        while (!stopped) {
            try {
                if (serverSocket.isClosed()) listen();
                serve(new SocketUpnpStream(router.getProtocolFactory(), serverSocket.accept(), timeoutMs));
            } catch (IOException | OutOfMemoryError e) {
                // Stopped, or something that passes: no file or memory left for a connection just now, or no network
                // for a moment. Android ends the listening socket with the address it is on; jUPnP counts up to three
                // seconds without a network as no change, and goes on announcing the port.
                close(serverSocket);
                if (stopped || !pause()) return;
            }
        }
    }

    private void serve(UpnpStream stream) {
        try {
            threads.execute(stream);
        } catch (RejectedExecutionException | OutOfMemoryError e) {
            stream.rejected(e);
        }
    }

    private static boolean pause() {
        try {
            Thread.sleep(RETRY_MS);
            return true;
        } catch (InterruptedException e) {
            return false;
        }
    }

    private static class SocketUpnpStream extends UpnpStream {

        private final Socket socket;
        private final int timeoutMs;
        private final long arrivesBy;

        SocketUpnpStream(ProtocolFactory protocolFactory, Socket socket, int timeoutMs) {
            super(protocolFactory);
            this.socket = socket;
            this.timeoutMs = timeoutMs;
            // From now, not from its turn: connections that send nothing would each take their time one after another.
            this.arrivesBy = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        }

        @Override
        public void run() {
            try {
                StreamResponseMessage response = answer();
                write(response);
                responseSent(response);
            } catch (Exception | VirtualMachineError e) {
                // Errors too: out of memory, or out of stack in Android's XML parser, which goes one call deeper with
                // every nested element. Nothing a request holds may end the app.
                responseException(e);
            } finally {
                close(socket);
            }
        }

        @Override
        public void rejected(Throwable failure) {
            super.rejected(failure);
            close(socket);
        }

        /** Null is jUPnP's word for 404. */
        private StreamResponseMessage answer() throws IOException {
            BufferedSource source = Okio.buffer(Okio.source(socket));
            source.timeout().deadlineNanoTime(arrivesBy);
            StreamRequestMessage request;
            try {
                request = readHead(source);
                long length = bodyLength(request);
                if (length > MAX_BODY) return new StreamResponseMessage(new UpnpResponse(413, "Payload Too Large"));
                if (length > 0) readBody(source, length, request);
            } catch (EOFException | IllegalArgumentException e) {
                // Cut short, a head over its limit, or not HTTP.
                return new StreamResponseMessage(UpnpResponse.Status.BAD_REQUEST);
            }
            return process(request);
        }

        private StreamRequestMessage readHead(BufferedSource source) throws IOException {
            String line = source.readUtf8LineStrict(MAX_HEAD);
            String[] parts = line.split(" ", 3);
            if (parts.length < 2) throw new IllegalArgumentException("Request line");
            StreamRequestMessage request = new StreamRequestMessage(UpnpRequest.Method.getByHttpName(parts[0]), URI.create(parts[1]));
            UpnpHeaders headers = new UpnpHeaders();
            int left = MAX_HEAD - line.length();
            while (!(line = source.readUtf8LineStrict(left)).isEmpty()) {
                left = Math.max(0, left - line.length() - 2);
                int colon = line.indexOf(':');
                if (colon > 0) headers.add(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
            }
            request.setHeaders(headers);
            request.setConnection(new SocketConnection(socket));
            return request;
        }

        private long bodyLength(StreamRequestMessage request) {
            String header = request.getHeaders().getFirstHeader("Content-Length");
            long length = header == null ? 0 : Long.parseLong(header);
            if (length < 0) throw new IllegalArgumentException("Content-Length");
            return length;
        }

        private void readBody(BufferedSource source, long length, StreamRequestMessage request) throws IOException {
            // Takes memory as the bytes arrive, not for the length the header names.
            byte[] body = source.readByteArray(length);
            if (request.isContentTypeMissingOrText()) request.setBodyCharacters(body);
            else request.setBody(UpnpMessage.BodyType.BYTES, body);
        }

        private void write(StreamResponseMessage response) throws IOException {
            BufferedSink sink = Okio.buffer(Okio.sink(socket));
            sink.timeout().deadline(timeoutMs, TimeUnit.MILLISECONDS);
            if (response == null) response = new StreamResponseMessage(UpnpResponse.Status.NOT_FOUND);
            byte[] body = response.hasBody() ? response.getBodyBytes() : new byte[0];
            writeLine(sink, "HTTP/1.1 " + response.getOperation().getStatusCode() + " " + Objects.requireNonNullElse(response.getOperation().getStatusMessage(), ""));
            for (Map.Entry<String, List<String>> header : response.getHeaders().entrySet()) {
                if (header.getKey() == null) continue;
                for (String value : header.getValue()) writeLine(sink, header.getKey() + ": " + value);
            }
            writeLine(sink, "Content-Length: " + body.length);
            writeLine(sink, "");
            sink.write(body).flush();
        }

        private void writeLine(BufferedSink sink, String line) throws IOException {
            sink.writeString(line, StandardCharsets.ISO_8859_1).writeUtf8("\r\n");
        }
    }

    private record SocketConnection(Socket socket) implements Connection {

        @Override
        public boolean isOpen() {
            return !socket.isClosed();
        }

        @Override
        public InetAddress getRemoteAddress() {
            return socket.getInetAddress();
        }

        @Override
        public InetAddress getLocalAddress() {
            return socket.getLocalAddress();
        }
    }

    public record Configuration(int listenPort) implements StreamServerConfiguration {

        @Override
        public int getListenPort() {
            return listenPort;
        }
    }
}
