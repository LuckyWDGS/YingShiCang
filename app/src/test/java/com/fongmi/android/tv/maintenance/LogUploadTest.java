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
        assertRejected(502, "Internal Server Error", "日志服务器暂时不可用（HTTP 502），日志已保留，请稍后再试");
        assertRejected(400, "{\"error\": \"Checksum mismatch\"}", "日志服务器未接受这批日志（HTTP 400 Checksum mismatch），日志已保留");
        assertRejected(400, "{\"error\": \"<script>x</script>\"}", "日志服务器未接受这批日志（HTTP 400），日志已保留");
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
            String receipt = new LogUploader().upload(ring, List.of(new LogUploader.Receiver("r2", "http://127.0.0.1:" + closed + "/logs"),
                    new LogUploader.Receiver("aliyun", aliyun.url())), "", "", "auto:crash");
            assertTrue(receipt.contains("test-report"));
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
    private static final class OneShot implements AutoCloseable {
        final ServerSocket server;
        final CompletableFuture<Map<String,String>> headers = new CompletableFuture<>();
        OneShot(int status) throws IOException {
            server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            Thread worker = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(10000); InputStream in = new BufferedInputStream(socket.getInputStream()); line(in);
                    Map<String,String> seen = new TreeMap<>(String.CASE_INSENSITIVE_ORDER); String header;
                    while (!(header = line(in)).isEmpty()) { int colon = header.indexOf(':'); seen.put(header.substring(0, colon), header.substring(colon + 1).trim()); }
                    int length = Integer.parseInt(seen.get("Content-Length"));
                    for (int i = 0; i < length; i++) if (in.read() < 0) throw new EOFException();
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
            if(valid)assertTrue(new LogUploader().upload(ring,url,deviceInfo,deviceId).contains("test-report"));
            else assertThrows(IOException.class,()->new LogUploader().upload(ring,url,deviceInfo,deviceId));
            served.get(10,TimeUnit.SECONDS);
            ByteArrayOutputStream out=new ByteArrayOutputStream();ring.stream(ring.snapshot(),out);
            assertEquals(valid?"during\n":"before\nduring\n",out.toString("UTF-8"));
        }
        return headers;
    }
}
