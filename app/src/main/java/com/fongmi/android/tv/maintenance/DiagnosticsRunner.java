package com.fongmi.android.tv.maintenance;

import android.content.Context;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.diagnostics.DeviceId;
import com.fongmi.android.tv.diagnostics.DeviceReport;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.diagnostics.MediaProbe;
import com.fongmi.android.tv.diagnostics.PlaybackHealth;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Future;

/**
 * What the diagnostics page does, apart from how a screen shows it: the manual log upload and the short speed
 * sample. The phone's page (MaintenanceActivity) and the TV's settings (日志上传与诊断) both run this, so the two
 * cannot drift apart. One operation at a time; starting or cancelling one makes an older one's answer be dropped.
 * The listener is called on the main thread.
 */
public final class DiagnosticsRunner {

    public interface Listener {

        void result(String message);

        /** The same as result, for what the upload says: the screen keeps it beside the upload button too. */
        void upload(String message);
    }

    private final Listener listener;
    private Future<?> task;
    private MediaProbe probe;
    private LogUploader uploader;
    private int operation;

    public DiagnosticsRunner(Listener listener) {
        this.listener = listener;
    }

    public static String usage(Context context) {
        return String.format(Locale.ROOT, "%.3f MB / 10 MB", DiagnosticLog.size(context) / 1_000_000.0);
    }

    public void cancel() {
        operation++;
        if (probe != null) probe.cancel();
        if (uploader != null) uploader.cancel();
        if (task != null) task.cancel(true);
    }

    /** Samples the line last played, or the address typed. */
    public void probe(boolean previous, String typed) {
        if (PlaybackHealth.active()) {
            listener.result("请先退出播放器，避免测速争抢播放带宽");
            return;
        }
        PlaybackHealth.Stream stream = previous ? PlaybackHealth.lastStream() : new PlaybackHealth.Stream(typed == null ? "" : typed.trim(), Map.of());
        if (stream == null || stream.url().isEmpty()) {
            listener.result("暂无线路，请先播放视频或输入真实媒体地址");
            return;
        }
        cancel();
        int token = operation;
        probe = new MediaProbe();
        MediaProbe current = probe;
        listener.result("正在采样真实媒体数据…");
        task = MaintenanceTasks.submit(() -> {
            try {
                MediaProbe.Result data = current.run(stream.url(), stream.headers());
                App.post(() -> {
                    if (token == operation) listener.result(String.format(Locale.ROOT, "%s：%.2f Mbps（%.2f MB/s）\n读取 %.2f MB，用时 %d ms，响应 %d ms\n仅短时吞吐样本，解码与长期稳定性未验证", data.kind(), data.mbps(), data.mbps() / 8, data.bytes() / 1_000_000.0, data.elapsedMs(), data.firstResponseMs()));
                });
            } catch (Exception e) {
                App.post(() -> {
                    if (token == operation) listener.result("测试未完成：" + e.getMessage());
                });
            }
        });
    }

    public void upload(Context context) {
        java.util.List<LogUploader.Receiver> receivers = LogUploader.receivers();
        if (receivers.isEmpty()) {
            listener.upload("此版本未内置日志服务地址，无法上传。");
            return;
        }
        cancel();
        int token = operation;
        uploader = new LogUploader();
        LogUploader current = uploader;
        listener.upload("正在上传日志，等待服务器保存回执…");
        Context app = context.getApplicationContext();
        task = MaintenanceTasks.submit(() -> {
            try {
                String receipt = current.upload(DiagnosticLog.store(), receivers, DeviceReport.encode(app), DeviceId.get(app), "manual");
                App.post(() -> {
                    if (token == operation) listener.upload(receipt);
                });
            } catch (Throwable e) {
                // An Error as well: the task kept it to itself and the page went on saying 正在上传 (Android 12 and older).
                String why = e instanceof java.io.IOException ? e.getMessage() : "应用内部错误（" + e.getClass().getSimpleName() + "），日志已保留";
                App.post(() -> {
                    if (token == operation) listener.upload("未完成上传／清理：" + why);
                });
            }
        });
    }
}
