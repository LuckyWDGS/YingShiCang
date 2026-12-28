package com.fongmi.android.tv.maintenance;

import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.diagnostics.DeviceId;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.diagnostics.RingLog;
import com.google.gson.Gson;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.*;

/**
 * Sends one batch of the diagnostic log, gzip-compressed, and clears it once the receiver confirms it.
 *
 * The receiver's gateway hands a text/plain body to the function as text: a 7-10 MB log made the 256 MB
 * function fail about one time in three (HTTP 502, measured 2026-11-25), and any byte that is not valid
 * UTF-8 changes on the way, so the checksum no longer matches (HTTP 400). A binary body arrives byte for
 * byte and is about a tenth of the size. The checksum, the size in the receipt and the stored object are
 * those of the compressed bytes; scripts/fetch_logs.py unpacks it on download.
 */
public final class LogUploader {
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static final MediaType GZIP = MediaType.get("application/gzip");
    private static final String PACKED = "ysc-log-upload";
    private volatile Call call;
    private volatile boolean canceled;
    public void cancel() { canceled = true; Call request = call; if (request != null) request.cancel(); }
    private static final class Receipt { String batchId, reportId, sha256; long bytes; boolean persisted; }

    /** The receiver answered, but did not take the batch. */
    public static final class Rejected extends IOException {
        public final int status;
        public final String reason;
        Rejected(int status, String reason) {
            super(message(status, reason));
            this.status = status;
            this.reason = reason;
        }
        /** Plain words first (user 2026-12-23), then the status and the receiver's word, which a report is traced by. */
        private static String message(int status, String reason) {
            String detail = "（HTTP " + status + (reason.isEmpty() ? "" : " " + reason) + "）";
            if (status == 429) return "今天的上传次数用完了" + detail + "，请过一天再传。";
            if (status >= 500) return "服务器暂时不可用" + detail + "，请稍后再点一次。";
            return "服务器没有收下这批日志" + detail + "。";
        }
    }

    /** Another upload is running, the automatic one as a rule: nothing failed, so it has a type of its own. */
    public static final class Busy extends IOException {
        Busy() { super("已有日志上传正在进行"); }
    }

    /**
     * What an upload came to: the number the receiver filed the batch under (empty: there was nothing to send), and
     * whether the batch could be deleted here afterwards. One that could not is sent once more by the next upload.
     * {@code note}: what the user is told became of the configuration's address (UploadAddress), "" for nothing.
     */
    public record Sent(String reportId, boolean cleared, String note) {
        Sent(String reportId, boolean cleared) { this(reportId, cleared, ""); }
        public boolean nothing() { return reportId.isEmpty(); }
    }

    /** Where a batch can go, tried in order: the name is logged and told to the next receiver when one fails. */
    public record Receiver(String name, String url) {}

    /**
     * The receivers this build knows (user 2026-12-17): R2 first, then Aliyun when R2 cannot be reached. Some networks
     * in mainland China reset Cloudflare's connections (the update mirror's logs, 2026-12-17), so Aliyun stays the
     * fallback; uploads that fell back say why (upload.why in the device facts), to tell whether Aliyun is still needed.
     */
    public static java.util.List<Receiver> receivers() {
        java.util.List<Receiver> list = new java.util.ArrayList<>();
        String r2 = ServiceSettings.r2LogsUrl().trim();
        String aliyun = ServiceSettings.logsUrl().trim();
        if (!r2.isEmpty()) list.add(new Receiver("r2", r2));
        if (!aliyun.isEmpty()) list.add(new Receiver("aliyun", aliyun));
        return list;
    }

    public Sent upload(RingLog store, String endpoint) throws IOException {
        return upload(store, endpoint, "");
    }

    public Sent upload(RingLog store, String endpoint, String deviceInfo) throws IOException {
        return upload(store, endpoint, deviceInfo, "");
    }

    public Sent upload(RingLog store, String endpoint, String deviceInfo, String deviceId) throws IOException {
        return upload(store, java.util.List.of(new Receiver("main", endpoint)), deviceInfo, deviceId, "manual");
    }

    public Sent upload(RingLog store, java.util.List<Receiver> receivers, String deviceInfo, String deviceId, String by) throws IOException {
        return upload(store, receivers, deviceInfo, deviceId, by, UploadAddress.NONE);
    }

    /**
     * @param deviceInfo base64url device facts for X-Device-Info, or empty to omit the header.
     * @param deviceId   anonymous {@link DeviceId} the server files this device's logs under, or empty.
     * @param by         what asked for the upload: manual, or auto:reason,… (told to the receiver in upload.by)
     * @param address    the address of the configuration in use, which ends the log that is sent
     */
    public Sent upload(RingLog store, java.util.List<Receiver> receivers, String deviceInfo, String deviceId, String by, UploadAddress address) throws IOException {
        String asked = by == null || by.isEmpty() ? "manual" : by;
        if (receivers.isEmpty()) throw new IOException("此版本未内置日志服务地址，无法上传。");
        // An address that cannot be used is passed over; with none left the first one's problem is told.
        java.util.List<Receiver> usable = new java.util.ArrayList<>();
        IOException invalid = null;
        for (Receiver receiver : receivers) {
            try { MaintenanceHttp.validate(receiver.url()); usable.add(receiver); }
            catch (IOException error) { if (invalid == null) invalid = error; }
        }
        if (usable.isEmpty()) throw invalid;
        receivers = usable;
        if (!BUSY.compareAndSet(false, true)) throw new Busy();
        File packed = null;
        try {
            if (canceled) throw new InterruptedIOException("已取消");
            clearLeftovers();
            RingLog.Batch batch = store.snapshot();
            if (batch.bytes() == 0) return new Sent("", true);
            packed = File.createTempFile(PACKED, ".gz");
            Packed body = pack(store, batch, address, packed);
            String from = "", why = "";
            for (int i = 0; ; i++) {
                Receiver receiver = receivers.get(i);
                Route route = new Route(receiver.name(), from, why, asked, address.fact());
                long started = System.nanoTime();
                String reportId;
                try {
                    reportId = send(batch, body, receiver, withRoute(deviceInfo, route), deviceId);
                } catch (IOException error) {
                    log(outcome(error), receiver.name(), body, started);
                    // A refusal is the receiver's answer (bad batch, daily limit): the next one is not asked.
                    if (i + 1 >= receivers.size() || canceled || !unreachable(error)) throw error;
                    from = receiver.name();
                    why = kind(error);
                    continue;
                }
                boolean cleared = clear(store, batch);
                log(outcome(cleared), receiver.name(), body, started);
                return new Sent(reportId, cleared, address.note());
            }
        } finally {
            if (packed != null && !packed.delete()) packed.deleteOnExit();
            BUSY.set(false);
            call = null;
        }
    }

    /** The file of an upload whose process ended first: it is the log, and may end with an address, which is not to stay in a file. Only one upload runs (BUSY). */
    private static void clearLeftovers() {
        File[] left = new File(System.getProperty("java.io.tmpdir", ".")).listFiles((folder, name) -> name.startsWith(PACKED) && name.endsWith(".gz"));
        if (left != null) for (File file : left) file.delete();
    }

    /** The word log_upload has for a confirmed upload; LogSummary counts every one that begins with ok. */
    static String outcome(boolean cleared) {
        return cleared ? "ok" : "ok_uncleared";
    }

    /**
     * Deletes here what the receiver has confirmed; false when that did not work. The upload stands either way: until
     * 3.7.8 a file that could not be deleted counted as a receiver that failed, and Aliyun was sent the same batch again.
     */
    private static boolean clear(RingLog store, RingLog.Batch batch) {
        try {
            store.acknowledge(batch, batch.id());
            return true;
        } catch (Throwable left) {
            return false;
        }
    }

    /** @return the number the receiver filed the batch under, once its receipt is found to be for this batch. */
    private String send(RingLog.Batch batch, Packed body, Receiver receiver, String deviceInfo, String deviceId) throws IOException {
        HttpUrl url = MaintenanceHttp.validate(receiver.url());
        Request.Builder request = new Request.Builder().url(url).post(RequestBody.create(body.file, GZIP))
                .header("X-Batch-Id", batch.id()).header("X-Content-SHA256", body.digest)
                .header("X-App-Version", BuildConfig.VERSION_NAME)
                .header("X-Log-Encoding", "gzip").header("X-Log-Bytes", String.valueOf(body.raw));
        if (deviceInfo != null && deviceInfo.matches("[A-Za-z0-9_-]{1,8000}")) request.header("X-Device-Info", deviceInfo);
        if (deviceId != null && deviceId.matches(DeviceId.PATTERN)) request.header("X-Device-Id", deviceId);
        call = MaintenanceHttp.CLIENT.newCall(request.build());
        if (canceled) { call.cancel(); throw new InterruptedIOException("已取消"); }
        Receipt receipt;
        try (Response response = call.execute()) {
            if (!response.isSuccessful()) throw new Rejected(response.code(), reason(response));
            receipt = new Gson().fromJson(MaintenanceHttp.text(response, 8192), Receipt.class);
        } catch (RuntimeException error) { throw new Unconfirmed("服务器未返回有效上传回执", error); }
        if (receipt == null || !receipt.persisted || !batch.id().equals(receipt.batchId)
                || receipt.bytes != body.sent || !body.digest.equals(receipt.sha256)
                || receipt.reportId == null || !receipt.reportId.matches("[a-zA-Z0-9-]{1,80}"))
            throw new Unconfirmed("上传尚未确认保存，日志已保留", null);
        return receipt.reportId;
    }

    /** A 200 whose body is no receipt for this batch: a network that answers for the receiver looks like this. */
    static final class Unconfirmed extends IOException {
        Unconfirmed(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Worth the next receiver: no answer, an answer that is no receipt, or the receiver failing on its side (5xx, 408).
     * A refusal (any other 4xx: a bad batch, the day's limit) is the answer, and a cancelled upload stops.
     */
    static boolean unreachable(IOException error) {
        if (error instanceof Rejected rejected) return rejected.status >= 500 || rejected.status == 408;
        if (error instanceof java.net.SocketTimeoutException) return true;
        return !(error instanceof InterruptedIOException) || "timeout".equals(error.getMessage());
    }

    /** One word for why a receiver failed (http_NNN, receipt, tls, dns, timeout, connect …). */
    static String kind(IOException error) {
        if (error instanceof Rejected rejected) return "http_" + rejected.status;
        if (error instanceof Unconfirmed) return "receipt";
        return com.fongmi.android.tv.api.config.ConfigFailure.kind(error);
    }

    /**
     * Why it failed, as one plain sentence for the user (2026-12-23); the speed tests use it too. An exception's own text
     * is never shown: a library's is English, names the host, or is not there at all.
     */
    static String explain(Throwable error) {
        if (error instanceof Rejected) return error.getMessage();
        // A fault of the app, of which the log says nothing: its class is all there is to report it by.
        if (!(error instanceof IOException failure)) return "应用内部出错（" + error.getClass().getSimpleName() + "）。";
        return switch (kind(failure)) {
            case "dns" -> "查不到服务器的地址，请检查网络后再点一次。";
            case "connect" -> "连不上服务器，请检查网络后再点一次。";
            case "socket" -> "连接中途断了，请再点一次。";
            case "eof" -> "服务器没答完就断开了，请再点一次。";
            // A clock that is wrong makes every certificate look out of date.
            case "tls" -> "安全连接没建立起来，请看看设备的日期和时间对不对，再点一次。";
            case "timeout" -> "服务器一直没有回应，请稍后再点一次。";
            case "receipt" -> "服务器没有确认收到，请稍后再点一次。";
            default -> "出了点意外，请再点一次。";
        };
    }

    /**
     * What the receiver is told about this upload (the device facts' "upload"): to, from and why, what asked, and whether
     * the log ends with the configuration's address (UploadAddress.fact; the address itself is never in the facts).
     */
    record Route(String to, String from, String why, String by, String address) {}

    /** The device facts with "upload" added (or alone when there are none); base64url JSON as sent. */
    static String withRoute(String deviceInfo, Route route) {
        com.google.gson.JsonObject facts = null;
        if (deviceInfo != null && deviceInfo.matches("[A-Za-z0-9_-]{1,8000}")) {
            try {
                okio.ByteString bytes = okio.ByteString.decodeBase64(deviceInfo);
                if (bytes != null) facts = com.google.gson.JsonParser.parseString(bytes.utf8()).getAsJsonObject();
            } catch (RuntimeException unreadable) {
                facts = null;
            }
        }
        if (facts == null) facts = new com.google.gson.JsonObject();
        com.google.gson.JsonObject upload = new com.google.gson.JsonObject();
        upload.addProperty("to", route.to());
        if (!route.from().isEmpty()) {
            upload.addProperty("from", route.from());
            upload.addProperty("why", route.why());
        }
        upload.addProperty("by", route.by());
        if (!route.address().isEmpty()) upload.addProperty("address", route.address());
        facts.add("upload", upload);
        String encoded = okio.ByteString.encodeUtf8(facts.toString()).base64Url().replace("=", "");
        return encoded.length() <= 8000 ? encoded : deviceInfo;
    }

    /** The packed body: the file, its SHA-256 and size as sent, and the size before compression. */
    private record Packed(File file, String digest, long sent, long raw) {}

    /**
     * Writes the summary (LogSummary), the batch and the configuration's address gzip-compressed into {@code target}. The batch is read twice: once for the summary, which comes first, once to send.
     * The address is in this file alone, not in the log on the device: digest and size cover it, so a receipt does too.
     * It has a line of its own, also after a log that breaks off inside one: fetch_logs.py takes it out by that.
     */
    private static Packed pack(RingLog store, RingLog.Batch batch, UploadAddress address, File target) throws IOException {
        byte[] lead = lead(store, batch, new com.fongmi.android.tv.diagnostics.LogSummary());
        byte[] tail = address.line(java.time.Instant.now().toString()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.security.MessageDigest hash;
        try { hash = java.security.MessageDigest.getInstance("SHA-256"); }
        catch (Exception e) { throw new IOException(e); }
        Counted out = new Counted(new java.util.zip.GZIPOutputStream(new java.security.DigestOutputStream(new FileOutputStream(target), hash), 8192));
        try (out) {
            out.write(lead);
            CleanLines log = new CleanLines(out);
            store.stream(batch, log);
            log.end();
            if (tail.length > 0 && out.last != '\n') out.write('\n');
            out.write(tail);
        }
        StringBuilder digest = new StringBuilder();
        for (byte b : hash.digest()) digest.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return new Packed(target, digest.toString(), target.length(), out.count);
    }

    /** How much was written before the compression, and with what it ended. */
    private static final class Counted extends FilterOutputStream {
        private long count;
        private int last = '\n';

        Counted(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
            last = b;
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            if (length <= 0) return;
            out.write(bytes, offset, length);
            count += length;
            last = bytes[offset + length - 1];
        }
    }

    /**
     * The summary's lines. They only help the reader: a fault in making them is named in their place and the log is
     * sent all the same (3.7.5 and 3.7.6 kept every log on Android 12 and older over one missing method here).
     */
    static byte[] lead(RingLog store, RingLog.Batch batch, com.fongmi.android.tv.diagnostics.LogSummary summary) throws IOException {
        String now = java.time.Instant.now().toString();
        StringBuilder head = new StringBuilder();
        try {
            store.stream(batch, new LineSink(summary));
            for (String line : summary.lines(now)) head.append(line).append('\n');
        } catch (RuntimeException | LinkageError fault) {
            head.setLength(0);
            head.append(now).append("\tupload_summary\tfailed error=").append(fault.getClass().getSimpleName()).append('\n');
        }
        return head.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /**
     * The log as it is sent. What 3.8.1 and older wrote waits in it after an update, and they left addresses of the network
     * and cookies written as JSON in an error's own words (user 2026-12-26: 不涉及到ip和网盘cookie): their lines are cleaned
     * once more. Those of this version, from its app_start on, are clean as they were written.
     */
    static final class CleanLines extends OutputStream {
        // Longer than any line the log takes; the rest of a file without line ends is not kept in memory.
        private static final int MAX_LINE = 65536;
        private final OutputStream out;
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();
        private boolean own;

        CleanLines(OutputStream out) {
            this.out = out;
        }

        @Override
        public void write(int b) throws IOException {
            if (b == '\n') {
                end();
                out.write(b);
            } else if (line.size() < MAX_LINE) {
                line.write(b);
            }
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            for (int i = offset; i < offset + length; i++) write(bytes[i]);
        }

        /** What is there of a line goes out, also of a last one that breaks off. */
        void end() throws IOException {
            if (line.size() == 0) return;
            // Not line.toString(Charset): Android has that one from 13 on only.
            String text = new String(line.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            line.reset();
            int start = text.indexOf("\tapp_start\t");
            if (start >= 0) own = text.startsWith(BuildConfig.VERSION_NAME + "/", start + "\tapp_start\t".length());
            out.write((own ? text : com.fongmi.android.tv.diagnostics.LogSanitizer.line(text)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    /** Hands the log's lines to the summary as they stream past. */
    private static final class LineSink extends OutputStream {
        private final com.fongmi.android.tv.diagnostics.LogSummary summary;
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();

        LineSink(com.fongmi.android.tv.diagnostics.LogSummary summary) {
            this.summary = summary;
        }

        @Override
        public void write(int b) {
            if (b == '\n') {
                // Not line.toString(Charset): Android has that one from 13 on only.
                summary.add(new String(line.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
                line.reset();
            } else if (line.size() < 16384) {
                line.write(b);
            }
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
            for (int i = offset; i < offset + length; i++) write(bytes[i]);
        }
    }

    /** The receiver's own word for a refusal ({"error": "Checksum mismatch"}), letters and spaces only. */
    static String reason(Response response) {
        try {
            ResponseBody body = response.body();
            if (body == null) return "";
            okio.BufferedSource source = body.source();
            source.request(512);
            String text = source.getBuffer().clone().readUtf8(Math.min(512, source.getBuffer().size()));
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\"error\"\\s*:\\s*\"([A-Za-z ]{1,40})\"").matcher(text);
            return matcher.find() ? matcher.group(1).trim() : "";
        } catch (Exception unreadable) {
            return "";
        }
    }

    private static String outcome(IOException error) {
        if (error instanceof Rejected rejected) return "http_" + rejected.status + (rejected.reason.isEmpty() ? "" : " reason=" + rejected.reason.replace(' ', '_'));
        return error.getClass().getSimpleName();
    }

    /** Sizes, the receiver and its answer only; a failure stays in the log for the next upload that succeeds. */
    private static void log(String outcome, String receiver, Packed body, long started) {
        DiagnosticLog.write(null, "log_upload", "outcome=" + outcome + " receiver=" + receiver + " bytes=" + body.raw + " sent=" + body.sent
                + " ms=" + java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
    }
}
