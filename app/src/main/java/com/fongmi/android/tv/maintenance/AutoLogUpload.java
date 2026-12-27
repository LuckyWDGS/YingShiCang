package com.fongmi.android.tv.maintenance;

import android.content.Context;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.diagnostics.AutoUploadState;
import com.fongmi.android.tv.diagnostics.DeviceId;
import com.fongmi.android.tv.diagnostics.DeviceReport;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.github.catvod.utils.Prefers;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Uploads the diagnostic log by itself after a serious failure (user 2026-12-17; crashes alone before): a crash (Java,
 * or native on Android 11+), the system ending the app as not responding, the start-up guard pausing loads, three
 * launches in a row whose configuration would not load, and three ends for want of memory within a day. 15s after the
 * launch or the failure; each reason once a UTC day, at most three automatic uploads a device a day, three attempts for
 * what waits (AutoUploadState). Every other upload stays manual; what goes along is the same (UploadAddress). The log stays on the device whatever happens.
 */
public final class AutoLogUpload {

    private static final long DELAY_MS = 15_000;
    private static final String LEDGER = "auto_upload_ledger";
    private static final String CONFIG_STREAK = "auto_upload_config_streak";
    private static final int CONFIG_LAUNCHES = 3;
    private static final AtomicBoolean SCHEDULED = new AtomicBoolean();
    private static final AtomicBoolean CONFIG_COUNTED = new AtomicBoolean();

    private AutoLogUpload() {
    }

    /** A failure worth uploading for: kept in the marker, sent 15s later (or at the next launch). */
    public static void request(String reason) {
        if (!AutoUploadState.REASONS.contains(reason)) return;
        AutoUploadState.Ledger ledger = AutoUploadState.ledger(Prefers.getString(LEDGER), today());
        if (ledger.reasons().contains(reason)) {
            DiagnosticLog.write(null, "auto_upload", "skipped reasons=" + reason + " why=sent_today");
            return;
        }
        DiagnosticLog.requestUpload(reason);
        schedule(App.get());
    }

    /**
     * A VOD configuration load ended: a success clears the count; the first failure of a launch adds one, and three
     * launches in a row ask for an upload (a configuration that will not load leaves the app empty).
     */
    public static void configLoaded(boolean ok) {
        if (ok) {
            if (Prefers.getInt(CONFIG_STREAK) != 0) Prefers.put(CONFIG_STREAK, 0);
            return;
        }
        if (!CONFIG_COUNTED.compareAndSet(false, true)) return;
        int streak = Prefers.getInt(CONFIG_STREAK) + 1;
        Prefers.put(CONFIG_STREAK, streak);
        if (streak >= CONFIG_LAUNCHES) request(AutoUploadState.CONFIG_FAILING);
    }

    public static void schedule(Context context) {
        if (!SCHEDULED.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        App.post(() -> MaintenanceTasks.execute(() -> {
            SCHEDULED.set(false);
            run(app);
        }), DELAY_MS);
    }

    private static void run(Context context) {
        File marker = DiagnosticLog.crashMarker();
        List<LogUploader.Receiver> receivers = LogUploader.receivers();
        if (marker == null || !marker.exists() || receivers.isEmpty()) return;
        AutoUploadState.Pending pending = AutoUploadState.parse(read(marker));
        AutoUploadState.Ledger ledger = AutoUploadState.ledger(Prefers.getString(LEDGER), today());
        Set<String> due = AutoUploadState.due(pending, ledger);
        String reasons = String.join(",", pending.reasons());
        if (due.isEmpty()) {
            marker.delete();
            DiagnosticLog.write(context, "auto_upload", "skipped reasons=" + reasons + " why=sent_today");
            return;
        }
        if (ledger.count() >= AutoUploadState.DAILY_LIMIT) {
            // Kept for another day: today's automatic uploads are spent.
            DiagnosticLog.write(context, "auto_upload", "held reasons=" + reasons + " why=daily_limit");
            return;
        }
        if (pending.attempts() >= AutoUploadState.MAX_ATTEMPTS) {
            marker.delete();
            DiagnosticLog.write(context, "auto_upload", "gave_up reasons=" + reasons + " attempts=" + pending.attempts());
            return;
        }
        int attempt = pending.attempts() + 1;
        write(marker, new AutoUploadState.Pending(attempt, pending.reasons()).format());
        String sent = String.join(",", due);
        try {
            new LogUploader().upload(DiagnosticLog.store(), receivers, DeviceReport.encode(context), DeviceId.get(context), "auto:" + sent, UploadAddress.inUse());
            marker.delete();
            Prefers.put(LEDGER, AutoUploadState.sent(ledger, due).format());
            DiagnosticLog.write(context, "auto_upload", "ok reasons=" + sent + " attempt=" + attempt);
        } catch (Throwable e) {
            // An Error as well: on Android 12 and older three attempts were spent without a line saying why.
            DiagnosticLog.write(context, "auto_upload", "failed reasons=" + sent + " attempt=" + attempt + " error=" + e.getClass().getSimpleName());
        }
    }

    private static String today() {
        return LocalDate.now(ZoneOffset.UTC).toString();
    }

    private static String read(File marker) {
        try {
            return new String(Files.readAllBytes(marker.toPath()), StandardCharsets.US_ASCII);
        } catch (Exception e) {
            return "";
        }
    }

    private static void write(File marker, String text) {
        try (FileOutputStream out = new FileOutputStream(marker)) {
            out.write(text.getBytes(StandardCharsets.US_ASCII));
        } catch (Exception ignored) {
        }
    }
}
