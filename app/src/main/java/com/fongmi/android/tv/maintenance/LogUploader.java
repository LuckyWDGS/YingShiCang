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
        private static String message(int status, String reason) {
            String detail = "HTTP " + status + (reason.isEmpty() ? "" : " " + reason);
            if (status >= 500) return "日志服务器暂时不可用（" + detail + "），日志已保留，请稍后再试";
            return "日志服务器未接受这批日志（" + detail + "），日志已保留";
        }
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

    public String upload(RingLog store, String endpoint) throws IOException {
        return upload(store, endpoint, "");
    }

    public String upload(RingLog store, String endpoint, String deviceInfo) throws IOException {
        return upload(store, endpoint, deviceInfo, "");
    }

    public String upload(RingLog store, String endpoint, String deviceInfo, String deviceId) throws IOException {
        return upload(store, java.util.List.of(new Receiver("main", endpoint)), deviceInfo, deviceId, "manual");
    }

    /**
     * @param deviceInfo base64url device facts for X-Device-Info, or empty to omit the header.
     * @param deviceId   anonymous {@link DeviceId} the server files this device's logs under, or empty.
     * @param by         what asked for the upload: manual, or auto:reason,… (told to the receiver in upload.by)
     */
    public String upload(RingLog store, java.util.List<Receiver> receivers, String deviceInfo, String deviceId, String by) throws IOException {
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
        if (!BUSY.compareAndSet(false, true)) throw new IOException("已有日志上传正在进行");
        File packed = null;
        try {
            if (canceled) throw new InterruptedIOException("已取消");
            RingLog.Batch batch = store.snapshot();
            if (batch.bytes() == 0) return "没有待上传日志";
            packed = File.createTempFile("ysc-log-upload", ".gz");
            Packed body = pack(store, batch, packed);
            String from = "", why = "";
            for (int i = 0; ; i++) {
                Receiver receiver = receivers.get(i);
                Route route = new Route(receiver.name(), from, why, by == null || by.isEmpty() ? "manual" : by);
                long started = System.nanoTime();
                try {
                    String receipt = send(store, batch, body, receiver, withRoute(deviceInfo, route), deviceId);
                    log("ok", receiver.name(), body, started);
                    return receipt;
                } catch (IOException error) {
                    log(outcome(error), receiver.name(), body, started);
                    // A refusal is the receiver's answer (bad batch, daily limit): the next one is not asked.
                    if (i + 1 >= receivers.size() || canceled || !unreachable(error)) throw error;
                    from = receiver.name();
                    why = kind(error);
                }
            }
        } finally {
            if (packed != null && !packed.delete()) packed.deleteOnExit();
            BUSY.set(false);
            call = null;
        }
    }

    private String send(RingLog store, RingLog.Batch batch, Packed body, Receiver receiver, String deviceInfo, String deviceId) throws IOException {
        HttpUrl url = MaintenanceHttp.validate(receiver.url());
        Request.Builder request = new Request.Builder().url(url).post(RequestBody.create(body.file, GZIP))
                .header("X-Batch-Id", batch.id()).header("X-Content-SHA256", body.digest)
                .header("X-App-Version", BuildConfig.VERSION_NAME)
                .header("X-Log-Encoding", "gzip").header("X-Log-Bytes", String.valueOf(body.raw));
        if (deviceInfo != null && deviceInfo.matches("[A-Za-z0-9_-]{1,8000}")) request.header("X-Device-Info", deviceInfo);
        boolean identified = deviceId != null && deviceId.matches(DeviceId.PATTERN);
        if (identified) request.header("X-Device-Id", deviceId);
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
        store.acknowledge(batch, receipt.batchId);
        return "上传成功，已清理该批日志。\n请把设备 ID 和报告编号发给开发者：" + (identified ? deviceId + " / " : "") + receipt.reportId;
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

    /** What the receiver is told about this upload (the device facts' "upload"): to, from and why, and what asked. */
    record Route(String to, String from, String why, String by) {}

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
        facts.add("upload", upload);
        String encoded = okio.ByteString.encodeUtf8(facts.toString()).base64Url().replace("=", "");
        return encoded.length() <= 8000 ? encoded : deviceInfo;
    }

    /** The packed body: the file, its SHA-256 and size as sent, and the size before compression. */
    private record Packed(File file, String digest, long sent, long raw) {}

    /**
     * Writes the summary (LogSummary) and the batch gzip-compressed into {@code target}. The batch is read twice: once
     * for the summary, which comes first, once to send.
     */
    private static Packed pack(RingLog store, RingLog.Batch batch, File target) throws IOException {
        byte[] lead = lead(store, batch, new com.fongmi.android.tv.diagnostics.LogSummary());
        java.security.MessageDigest hash;
        try { hash = java.security.MessageDigest.getInstance("SHA-256"); }
        catch (Exception e) { throw new IOException(e); }
        try (OutputStream out = new java.util.zip.GZIPOutputStream(new java.security.DigestOutputStream(new FileOutputStream(target), hash), 8192)) {
            out.write(lead);
            store.stream(batch, out);
        }
        StringBuilder digest = new StringBuilder();
        for (byte b : hash.digest()) digest.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return new Packed(target, digest.toString(), target.length(), lead.length + batch.bytes());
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
