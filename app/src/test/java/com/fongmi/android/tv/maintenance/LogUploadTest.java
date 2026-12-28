package com.fongmi.android.tv.maintenance;

import com.fongmi.android.tv.diagnostics.RingLog;
import org.junit.Test;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class LogUploadTest {
    @Test public void realReceiptClearsOnlyUploadedSnapshot() throws Exception { check(true, "", ""); }
    @Test public void falseReceiptDoesNotClearAnyLogs() throws Exception { check(false, "", ""); }
    /** The device facts go as they are, with where the upload went ("upload") added. */
    @Test public void deviceInfoIsSentAsHeader() throws Exception {
        com.google.gson.JsonObject facts = facts(check(true, "eyJtb2RlbCI6IlRWIn0", "").get("X-Device-Info"));
        assertEquals("TV", facts.get("model").getAsString());
        assertEquals("{\"to\":\"main\",\"by\":\"manual\"}", facts.get("upload").toString());
    }
    @Test public void malformedDeviceInfoLeavesOnlyTheRoute() throws Exception {
        String header = check(true, "bad value\r\nX-Evil: 1", "").get("X-Device-Info");
        assertEquals("{\"upload\":{\"to\":\"main\",\"by\":\"manual\"}}", facts(header).toString());
    }
    private static com.google.gson.JsonObject facts(String header) {
        return com.google.gson.JsonParser.parseString(new String(Base64.getUrlDecoder().decode(header), StandardCharsets.UTF_8)).getAsJsonObject();
    }
    @Test public void deviceIdIsSentAsHeader() throws Exception { assertEquals("K7Q2-9MZD", check(true, "", "K7Q2-9MZD").get("X-Device-Id")); }
    @Test public void malformedDeviceIdIsOmitted() throws Exception { assertNull(check(true, "", "k7q2/../x").get("X-Device-Id")); }
    /** A text body reaches the receiver's function as text (large ones exhaust it, odd bytes change); gzip arrives byte for byte. */
    @Test public void bodyIsTheGzippedLogWithItsOwnChecksum() throws Exception {
        Map<String,String> headers=check(true, "", "");
        assertEquals("application/gzip", headers.get("Content-Type"));
        assertEquals("gzip", headers.get("X-Log-Encoding"));
        String log = new String(new java.util.zip.GZIPInputStream(new ByteArrayInputStream(received)).readAllBytes(), StandardCharsets.UTF_8);
        // The summary comes first (six upload_summary lines), then the log as written.
        assertTrue(log.endsWith("\nbefore\n"));
        assertEquals(6, log.split("\tupload_summary\t", -1).length - 1);
        assertEquals(String.valueOf(log.getBytes(StandardCharsets.UTF_8).length), headers.get("X-Log-Bytes"));
        java.security.MessageDigest hash=java.security.MessageDigest.getInstance("SHA-256");
        StringBuilder hex=new StringBuilder(); for(byte b:hash.digest(received))hex.append(String.format("%02x",b&255));
        assertEquals(hex.toString(), headers.get("X-Content-SHA256"));
    }
    /** Android 12 and older lack a method the summary's reader called: every log stayed on the device (3.7.5, 3.7.6). */
    @Test public void aFaultInTheSummaryIsNamedAndTheLogIsStillSent() throws Exception {
        RingLog ring = ring();
        com.fongmi.android.tv.diagnostics.LogSummary broken = new com.fongmi.android.tv.diagnostics.LogSummary() {
            @Override public void add(String line) { throw new NoSuchMethodError("toString"); }
        };
        String lead = new String(LogUploader.lead(ring, ring.snapshot(), broken), StandardCharsets.UTF_8);
        assertTrue(lead, lead.matches("[^\t]+\tupload_summary\tfailed error=NoSuchMethodError\n"));
    }
    @Test public void refusalNamesTheStatusAndTheReceiversWordAndKeepsTheLog() throws Exception {
        assertRejected(502, "Internal Server Error", "服务器暂时不可用（HTTP 502），请稍后再点一次。");
        assertRejected(400, "{\"error\": \"Checksum mismatch\"}", "服务器没有收下这批日志（HTTP 400 Checksum mismatch）。");
        assertRejected(400, "{\"error\": \"<script>x</script>\"}", "服务器没有收下这批日志（HTTP 400）。");
        assertRejected(429, "{\"error\": \"Daily limit reached\"}", "今天的上传次数用完了（HTTP 429 Daily limit reached），请过一天再传。");
    }
    private void assertRejected(int status, String answer, String message) throws Exception {
        RingLog ring=new RingLog(Files.createTempDirectory("upload-test").toFile(),4096);ring.append("kept");
        try (ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))) {
            Thread worker=new Thread(()->{
                try(Socket socket=server.accept()){
                    socket.setSoTimeout(10000);InputStream in=new BufferedInputStream(socket.getInputStream());line(in);
                    String header;int length=0;
                    while(!(header=line(in)).isEmpty()) if(header.toLowerCase(Locale.ROOT).startsWith("content-length:"))length=Integer.parseInt(header.substring(15).trim());
                    for(int i=0;i<length;i++)if(in.read()<0)throw new EOFException();
                    byte[] body=answer.getBytes(StandardCharsets.UTF_8);
                    OutputStream out=socket.getOutputStream();out.write(("HTTP/1.1 "+status+" X\r\nContent-Length: "+body.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.write(body);out.flush();
                }catch(Throwable ignored){}
            });worker.setDaemon(true);worker.start();
            LogUploader.Rejected error=assertThrows(LogUploader.Rejected.class,()->new LogUploader().upload(ring,"http://127.0.0.1:"+server.getLocalPort()+"/logs","",""));
            assertEquals(message,error.getMessage());
            assertEquals(status,error.status);
            ByteArrayOutputStream out=new ByteArrayOutputStream();ring.stream(ring.snapshot(),out);
            assertEquals("kept\n",out.toString("UTF-8"));
        }
    }
    /** R2 first: an address that does not answer, or a receiver failing on its side, hands the batch to Aliyun, told why. */
    @Test public void fallsBackWhenTheFirstReceiverCannotBeReached() throws Exception {
        int closed; try (ServerSocket gone = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) { closed = gone.getLocalPort(); }
        try (OneShot aliyun = new OneShot(200)) {
            RingLog ring = ring();
            LogUploader.Sent sent = new LogUploader().upload(ring, List.of(new LogUploader.Receiver("r2", "http://127.0.0.1:" + closed + "/logs"),
                    new LogUploader.Receiver("aliyun", aliyun.url())), "", "", "auto:crash");
            assertEquals(new LogUploader.Sent("test-report", true), sent);
            assertEquals("{\"to\":\"aliyun\",\"from\":\"r2\",\"why\":\"connect\",\"by\":\"auto:crash\"}",
                    facts(aliyun.headers.get(10, TimeUnit.SECONDS).get("X-Device-Info")).get("upload").toString());
        }
    }
    @Test public void aServerErrorAlsoFallsBack() throws Exception {
        try (OneShot r2 = new OneShot(502); OneShot aliyun = new OneShot(200)) {
            new LogUploader().upload(ring(), List.of(new LogUploader.Receiver("r2", r2.url()), new LogUploader.Receiver("aliyun", aliyun.url())), "", "", "manual");
            assertEquals("r2", facts(r2.headers.get(10, TimeUnit.SECONDS).get("X-Device-Info")).getAsJsonObject("upload").get("to").getAsString());
            assertEquals("http_502", facts(aliyun.headers.get(10, TimeUnit.SECONDS).get("X-Device-Info")).getAsJsonObject("upload").get("why").getAsString());
        }
    }
    /** A refusal (the day's limit) is the receiver's answer: Aliyun is not asked and the log stays. */
    @Test public void aRefusalIsTheAnswer() throws Exception {
        try (OneShot r2 = new OneShot(429); OneShot aliyun = new OneShot(200)) {
            RingLog ring = ring();
            LogUploader.Rejected error = assertThrows(LogUploader.Rejected.class, () -> new LogUploader().upload(ring,
                    List.of(new LogUploader.Receiver("r2", r2.url()), new LogUploader.Receiver("aliyun", aliyun.url())), "", "", "manual"));
            assertEquals(429, error.status);
            r2.headers.get(10, TimeUnit.SECONDS);
            assertFalse(aliyun.headers.isDone());
            ByteArrayOutputStream out = new ByteArrayOutputStream(); ring.stream(ring.snapshot(), out);
            assertEquals("kept\n", out.toString("UTF-8"));
        }
    }
    /**
     * The receiver has the batch and a file of it cannot be cleared here (until 3.7.8 that counted as R2 failing: Aliyun was
     * sent the same batch, and the user was told that the upload had failed).
     */
    @Test public void whatIsConfirmedButNotClearedIsUploadedAndNotHandedOn() throws Exception {
        File directory = Files.createTempDirectory("upload-test").toFile();
        RingLog ring = new RingLog(directory, 4096); ring.append("kept");
        // A file that is not the one that was sent any more is not deleted, on any system.
        OneShot r2 = new OneShot(200, () -> { for (File file : directory.listFiles()) try (FileOutputStream out = new FileOutputStream(file, true)) { out.write('x'); } });
        try (r2; OneShot aliyun = new OneShot(200)) {
            LogUploader.Sent sent = new LogUploader().upload(ring,
                    List.of(new LogUploader.Receiver("r2", r2.url()), new LogUploader.Receiver("aliyun", aliyun.url())), "", "", "manual");
            assertEquals(new LogUploader.Sent("test-report", false), sent);
            assertFalse(aliyun.headers.isDone());
            // Its line in the log tells the two apart; LogSummary counts both as uploaded.
            assertEquals("ok_uncleared", LogUploader.outcome(sent.cleared()));
            assertEquals("ok", LogUploader.outcome(true));
            ByteArrayOutputStream out = new ByteArrayOutputStream(); ring.stream(ring.snapshot(), out);
            assertEquals("kept\nx", out.toString("UTF-8"));
        }
    }
    /** The address is the last line, the receipt covers it, and nothing but a word about it is in the facts. */
    @Test public void theAddressInUseEndsTheUploadedLogAndNothingElse() throws Exception {
        String address = "http://www.天天影视.com/tv.json";
        UploadAddress inUse = UploadAddress.of(address);
        try (OneShot r2 = new OneShot(502); OneShot aliyun = new OneShot(200)) {
            RingLog ring = ring();
            assertEquals(new LogUploader.Sent("test-report", true, "配置地址也一起发给作者了。"), new LogUploader().upload(ring,
                    List.of(new LogUploader.Receiver("r2", r2.url()), new LogUploader.Receiver("aliyun", aliyun.url())), "eyJtb2RlbCI6IlRWIn0", "K7Q2-9MZD", "manual", inUse));
            Map<String,String> headers = aliyun.headers.get(10, TimeUnit.SECONDS);
            String log = unpacked(aliyun.body);
            assertTrue(log, log.matches("(?s).*\nkept\n[^\t\n]+\tconfig_address\turl=" + java.util.regex.Pattern.quote(address) + "\n"));
            assertEquals(1, log.split("config_address", -1).length - 1);
            assertEquals(String.valueOf(log.getBytes(StandardCharsets.UTF_8).length), headers.get("X-Log-Bytes"));
            // The same batch at both, with the address in it: the receipt that clears the log is for all of it.
            assertArrayEquals(r2.body, aliyun.body);
            assertEquals("attached", facts(headers.get("X-Device-Info")).getAsJsonObject("upload").get("address").getAsString());
            headers.forEach((name, value) -> assertFalse(name, value.contains("天天影视")));
            assertFalse(new String(Base64.getUrlDecoder().decode(headers.get("X-Device-Info")), StandardCharsets.UTF_8).contains("天天影视"));
            assertEquals(0, ring.snapshot().bytes());
        }
    }
    /** What 3.8.1 wrote waits in the log after the update; it left these in an error's words (user 2026-12-26: 不涉及到ip和网盘cookie). */
    @Test public void linesOfAVersionBeforeAreCleanedOnTheirWayOut() throws Exception {
        RingLog ring = new RingLog(Files.createTempDirectory("upload-test").toFile(), 65536);
        String t = "2026-12-24T10:00:00Z\t", own = t + "note\tkept as written 10.9.9.9";
        ring.append(t + "app_start\t3.8.1/leanback");
        ring.append(t + "uncaught\tjava.net.ConnectException: Failed to connect to /192.168.1.8:9978");
        ring.append(t + "uncaught\torg.json.JSONException: {\"Cookie\":\"BDUSS=abc\"}");
        ring.append(t + "app_start\t" + com.fongmi.android.tv.BuildConfig.VERSION_NAME + "/leanback");
        // Never written by this version: it shows that its own lines are not gone through again.
        ring.append(own);
        ring.append(t + "app_start\t3.8.1/leanback");
        ring.append(t + "uncaught\tto 10.0.0.8:80 中文");
        try (OneShot server = new OneShot(200)) {
            new LogUploader().upload(ring, server.url());
            Map<String,String> headers = server.headers.get(10, TimeUnit.SECONDS);
            String log = unpacked(server.body);
            assertFalse(log, log.contains("192.168.1.8") || log.contains("BDUSS") || log.contains("10.0.0.8"));
            assertTrue(log, log.contains(t + "uncaught\tjava.net.ConnectException: Failed to connect to /[ip]:9978\n"));
            assertTrue(log, log.contains(own + "\n"));
            assertTrue(log, log.contains(t + "uncaught\tto [ip]:80 中文\n"));
            assertEquals(String.valueOf(log.getBytes(StandardCharsets.UTF_8).length), headers.get("X-Log-Bytes"));
            assertEquals("the receipt still clears the log itself", 0, ring.snapshot().bytes());
        }
    }
    /** The process ended inside a line of the log: the address would stand behind it, where the reader's script did not look for it. */
    @Test public void theAddressHasALineOfItsOwnWhateverTheLogEndedIn() throws Exception {
        String address = "http://www.example.com/tv.json";
        File directory = Files.createTempDirectory("upload-test").toFile();
        RingLog ring = new RingLog(directory, 4096); ring.append("kept");
        for (File file : directory.listFiles()) try (FileOutputStream out = new FileOutputStream(file, true)) { out.write("2026-12-26T00:00:00Z\tbroken\toff".getBytes(StandardCharsets.UTF_8)); }
        try (OneShot server = new OneShot(200)) {
            new LogUploader().upload(ring, List.of(new LogUploader.Receiver("main", server.url())), "", "", "auto:crash", UploadAddress.of(address));
            Map<String,String> headers = server.headers.get(10, TimeUnit.SECONDS);
            String log = unpacked(server.body);
            assertTrue(log, log.matches("(?s).*\tbroken\toff\n[^\t\n]+\tconfig_address\turl=" + java.util.regex.Pattern.quote(address) + "\n"));
            assertEquals(String.valueOf(log.getBytes(StandardCharsets.UTF_8).length), headers.get("X-Log-Bytes"));
        }
    }
    /** It can hold an address; the process that wrote it did not come to delete it. */
    @Test public void whatAnUploadLeftWhoseProcessEndedIsGoneWithTheNextOne() throws Exception {
        File left = File.createTempFile("ysc-log-upload", ".gz"), other = File.createTempFile("ysc-update", ".gz");
        try (OneShot server = new OneShot(200)) {
            new LogUploader().upload(ring(), server.url());
            assertFalse(left.exists());
            assertTrue(other.exists());
            String[] now = left.getParentFile().list((folder, name) -> name.startsWith("ysc-log-upload"));
            assertEquals(0, now.length);
        } finally { left.delete(); other.delete(); }
    }
    /** By hand or not: an upload somebody has pressed for is no reason to send a key along. */
    @Test public void anAddressThatIsNobodyElsesBusinessLeavesOnlyAWord() throws Exception {
        for (String by : List.of("manual", "auto:crash,config")) {
            assertEquals("kept:query", withoutAddress(by, UploadAddress.of("http://www.example.com/tv.json?token=abc")).get("address").getAsString());
            assertEquals("kept:ip", withoutAddress(by, UploadAddress.of("http://192.168.1.8/example.json")).get("address").getAsString());
            assertNull(withoutAddress(by, UploadAddress.of("")).get("address"));
        }
    }
    private static com.google.gson.JsonObject withoutAddress(String by, UploadAddress address) throws Exception {
        try (OneShot server = new OneShot(200)) {
            new LogUploader().upload(ring(), List.of(new LogUploader.Receiver("main", server.url())), "", "", by, address);
            Map<String,String> headers = server.headers.get(10, TimeUnit.SECONDS);
            String log = unpacked(server.body);
            assertTrue(log, log.endsWith("\nkept\n"));
            assertFalse(log, log.contains("example"));
            return facts(headers.get("X-Device-Info")).getAsJsonObject("upload");
        }
    }
    private static String unpacked(byte[] body) throws IOException {
        return new String(new java.util.zip.GZIPInputStream(new ByteArrayInputStream(body)).readAllBytes(), StandardCharsets.UTF_8);
    }
    /** The automatic upload holds the lock: that is no failure of this one, and it can be tried again once the other is through. */
    @Test public void anUploadBesideAnotherIsBusyAndNothingElse() throws Exception {
        CountDownLatch asked = new CountDownLatch(1), answer = new CountDownLatch(1);
        try (OneShot server = new OneShot(200, () -> { asked.countDown(); answer.await(10, TimeUnit.SECONDS); })) {
            CompletableFuture<LogUploader.Sent> first = CompletableFuture.supplyAsync(() -> {
                try { return new LogUploader().upload(ring(), server.url()); } catch (IOException error) { throw new UncheckedIOException(error); }
            });
            try {
                assertTrue(asked.await(10, TimeUnit.SECONDS));
                RingLog waiting = ring();
                assertThrows(LogUploader.Busy.class, () -> new LogUploader().upload(waiting, server.url()));
            } finally { answer.countDown(); }
            assertEquals("test-report", first.get(10, TimeUnit.SECONDS).reportId());
        }
        try (OneShot free = new OneShot(200)) { assertFalse(new LogUploader().upload(ring(), free.url()).nothing()); }
    }
    @Test public void anEmptyLogSendsNothing() throws Exception {
        try (OneShot server = new OneShot(200)) {
            assertTrue(new LogUploader().upload(new RingLog(Files.createTempDirectory("upload-test").toFile(), 4096), server.url()).nothing());
            assertFalse(server.headers.isDone());
        }
    }
    /** Every kind has a sentence of its own, in Chinese alone: a library's text is English and names the host. */
    @Test public void aFailureIsToldInOnePlainSentenceForItsKind() {
        String host = "logs.example.com";
        Map<String, IOException> kinds = new LinkedHashMap<>();
        kinds.put("dns", new UnknownHostException("Unable to resolve host \"" + host + "\": No address associated with hostname"));
        kinds.put("connect", new ConnectException("Failed to connect to " + host + "/192.0.2.1:443"));
        kinds.put("socket", new SocketException("Connection reset"));
        kinds.put("eof", new IOException("unexpected end of stream on https://" + host + "/...", new EOFException("\\n not found: limit=0")));
        kinds.put("tls", new javax.net.ssl.SSLHandshakeException("Chain validation failed"));
        kinds.put("timeout", new SocketTimeoutException("failed to connect to " + host + " after 15000ms"));
        kinds.put("receipt", new LogUploader.Unconfirmed("x", null));
        kinds.put("other", new IOException("Cannot rotate log"));
        Set<String> sentences = new HashSet<>();
        kinds.forEach((kind, error) -> {
            assertEquals(kind, LogUploader.kind(error));
            String sentence = LogUploader.explain(error);
            assertTrue(sentence, sentence.matches("[^A-Za-z0-9]+。"));
            assertTrue(sentence, sentences.add(sentence));
        });
        assertEquals(LogUploader.explain(kinds.get("timeout")), LogUploader.explain(new InterruptedIOException("timeout")));
        assertEquals(LogUploader.explain(kinds.get("other")), LogUploader.explain(new FileNotFoundException()));
        // The app's own fault keeps its class: the log has no line for it.
        assertEquals("应用内部出错（NoSuchMethodError）。", LogUploader.explain(new NoSuchMethodError("No virtual method toString(Charset)")));
    }
    @Test public void timeoutsAndUnreadableReceiptsMoveOnCancellationDoesNot() {
        assertTrue(LogUploader.unreachable(new java.net.SocketTimeoutException("connect timed out")));
        assertTrue(LogUploader.unreachable(new InterruptedIOException("timeout")));
        assertTrue(LogUploader.unreachable(new LogUploader.Unconfirmed("x", null)));
        assertFalse(LogUploader.unreachable(new InterruptedIOException("已取消")));
        assertTrue(LogUploader.unreachable(new LogUploader.Rejected(408, "")));
        assertFalse(LogUploader.unreachable(new LogUploader.Rejected(400, "Checksum mismatch")));
        assertEquals("receipt", LogUploader.kind(new LogUploader.Unconfirmed("x", null)));
        assertEquals("tls", LogUploader.kind(new javax.net.ssl.SSLHandshakeException("reset")));
    }
    private static RingLog ring() throws IOException {
        RingLog ring = new RingLog(Files.createTempDirectory("upload-test").toFile(), 4096); ring.append("kept"); return ring;
    }
    /** Answers one request: a receipt for it (200) or a refusal with that status; keeps the request's headers. */
    static final class OneShot implements AutoCloseable {
        interface Step { void run() throws Exception; }
        final ServerSocket server;
        final CompletableFuture<Map<String,String>> headers = new CompletableFuture<>();
        /** What came with the headers; there once they are. */
        volatile byte[] body;
        OneShot(int status) throws IOException { this(status, () -> {}); }
        /** @param before what happens once the request is here and before it is answered. */
        OneShot(int status, Step before) throws IOException {
            server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            Thread worker = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(10000); InputStream in = new BufferedInputStream(socket.getInputStream()); line(in);
                    Map<String,String> seen = new TreeMap<>(String.CASE_INSENSITIVE_ORDER); String header;
                    while (!(header = line(in)).isEmpty()) { int colon = header.indexOf(':'); seen.put(header.substring(0, colon), header.substring(colon + 1).trim()); }
                    int length = Integer.parseInt(seen.get("Content-Length"));
                    byte[] data = new byte[length];
                    for (int i = 0; i < length; i++) { int b = in.read(); if (b < 0) throw new EOFException(); data[i] = (byte) b; }
                    this.body = data;
                    before.run();
                    String json = status == 200 ? "{\"persisted\":true,\"batchId\":\"" + seen.get("X-Batch-Id") + "\",\"reportId\":\"test-report\",\"sha256\":\""
                            + seen.get("X-Content-SHA256") + "\",\"bytes\":" + length + "}" : "{\"error\": \"Daily limit reached\"}";
                    byte[] body = json.getBytes(StandardCharsets.UTF_8);
                    OutputStream out = socket.getOutputStream();
                    out.write(("HTTP/1.1 " + status + " X\r\nContent-Type: application/json\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(body); out.flush();
                    headers.complete(seen);
                } catch (Throwable e) { headers.completeExceptionally(e); }
            });
            worker.setDaemon(true); worker.start();
        }
        String url() { return "http://127.0.0.1:" + server.getLocalPort() + "/logs"; }
        @Override public void close() throws IOException { server.close(); }
    }
    private byte[] received;
    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); int b;
        while ((b=in.read())!=-1 && b!=10) { if(b!=13)out.write(b); }
        return out.toString("UTF-8");
    }
    /** @return the request headers the server received. */
    private Map<String,String> check(boolean valid, String deviceInfo, String deviceId) throws Exception {
        RingLog ring=new RingLog(Files.createTempDirectory("upload-test").toFile(),4096);ring.append("before");
        Map<String,String> headers=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try (ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))) {
            CompletableFuture<Void> served=new CompletableFuture<>();
            Thread worker=new Thread(()->{
                try(Socket socket=server.accept()){
                    socket.setSoTimeout(10000);InputStream in=new BufferedInputStream(socket.getInputStream());line(in);
                    String header;
                    while(!(header=line(in)).isEmpty()) { int colon=header.indexOf(':');headers.put(header.substring(0,colon),header.substring(colon+1).trim()); }
                    int length=Integer.parseInt(headers.get("Content-Length"));
                    byte[] data=new byte[length];
                    for(int i=0;i<length;i++){int b=in.read();if(b<0)throw new EOFException();data[i]=(byte)b;}
                    received=data;
                    ring.append("during");
                    String id=valid?headers.get("X-Batch-Id"):"wrong";
                    String sha=headers.get("X-Content-SHA256");
                    String json="{\"persisted\":true,\"batchId\":\""+id+"\",\"reportId\":\"test-report\",\"sha256\":\""+sha+"\",\"bytes\":"+length+"}";
                    byte[] body=json.getBytes(StandardCharsets.UTF_8);
                    OutputStream out=socket.getOutputStream();out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "+body.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.write(body);out.flush();
                    served.complete(null);
                }catch(Throwable e){served.completeExceptionally(e);}
            });worker.setDaemon(true);worker.start();
            String url="http://127.0.0.1:"+server.getLocalPort()+"/logs";
            if(valid)assertEquals(new LogUploader.Sent("test-report",true),new LogUploader().upload(ring,url,deviceInfo,deviceId));
            else assertThrows(IOException.class,()->new LogUploader().upload(ring,url,deviceInfo,deviceId));
            served.get(10,TimeUnit.SECONDS);
            ByteArrayOutputStream out=new ByteArrayOutputStream();ring.stream(ring.snapshot(),out);
            assertEquals(valid?"during\n":"before\nduring\n",out.toString("UTF-8"));
        }
        return headers;
    }
}
