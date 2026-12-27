package com.fongmi.android.tv.maintenance;

import android.content.Context;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.diagnostics.DeviceId;
import com.fongmi.android.tv.diagnostics.DeviceReport;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.diagnostics.MediaProbe;
import com.fongmi.android.tv.diagnostics.PlaybackHealth;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.function.Supplier;

/**
 * What the diagnostics page does, apart from how a screen shows it: the manual log upload and the short speed
 * sample. The phone's page (MaintenanceActivity) and the TV's settings (日志上传与诊断) both run this, so the two
 * cannot drift apart. The upload and each of the two tests stands at a state of its own, which the task that does the
 * work reports (user 2026-12-23; before, one text served all three and nothing but its words said how it had ended).
 * One operation at a time: an upload is left to finish, a test gives way to whatever is started next. Called on the
 * main thread only, and calls the listener there.
 */
public final class DiagnosticsRunner {

    /** What has a state: the upload, the test of the line last played and the test of the address typed. */
    public enum Job {UPLOAD, LAST_LINE, TYPED}

    /** BUSY: another upload, the automatic one as a rule, was at it. NOTHING: there was no log to send. REFUSED: a test that was not started. */
    public enum Step {IDLE, RUNNING, DONE, FAILED, CANCELLED, BUSY, NOTHING, REFUSED}

    /**
     * Where a job stands: {@code word} goes beside the name of its row (empty: nothing does), {@code text} says it in
     * full, and {@code report} is the number a confirmed upload is filed under.
     */
    public record State(Step step, String word, String text, String report) {
        private State(Step step, String word, String text) {
            this(step, word, text, "");
        }
    }

    public interface Listener {

        /** The state of this job is another one now. */
        void changed(Job job);
    }

    /** The upload itself, apart from where its log and its facts come from. */
    interface Sender {

        LogUploader.Sent send(LogUploader uploader) throws IOException;
    }

    private static final State IDLE = new State(Step.IDLE, "", "");
    private static final State WAIT = new State(Step.REFUSED, "", "日志正在上传，传完再测");

    private final Map<Job, State> states = new EnumMap<>(Job.class);
    /** The tests pressed during the upload that runs; what they measured before stays and is seen again after it. */
    private final Set<Job> waiting = EnumSet.noneOf(Job.class);
    private final Listener listener;
    private final Executor main;
    private Job running;
    private Runnable abort;
    private Future<?> task;
    private int operation, lastUpload;

    public DiagnosticsRunner(Listener listener) {
        this(listener, App::post);
    }

    DiagnosticsRunner(Listener listener, Executor main) {
        this.listener = listener;
        this.main = main;
    }

    public static String usage(Context context) {
        return String.format(Locale.ROOT, "%.3f MB / 10 MB", DiagnosticLog.size(context) / 1_000_000.0);
    }

    public State state(Job job) {
        // 传完再测 is true as long as the upload runs, not after it.
        return running == Job.UPLOAD && waiting.contains(job) ? WAIT : states.getOrDefault(job, IDLE);
    }

    /** Ends what runs, if anything does; the other rows keep what they stand at. @return the answer to the press. */
    public String cancel() {
        Job ended = stop();
        return ended == null ? "没有正在进行的测速或上传" : state(ended).text();
    }

    /** Samples the line last played, or the address typed. */
    public void probe(boolean previous, String typed) {
        Job job = previous ? Job.LAST_LINE : Job.TYPED;
        // An upload is not broken off for a sample: it sends a batch and takes one of the day's twenty places.
        if (running == Job.UPLOAD) {
            waiting.add(job);
            listener.changed(job);
            return;
        }
        if (PlaybackHealth.active()) {
            refuse(job, "请先退出播放器，避免测速争抢播放带宽");
            return;
        }
        PlaybackHealth.Stream stream = previous ? PlaybackHealth.lastStream() : new PlaybackHealth.Stream(typed == null ? "" : typed.trim(), Map.of());
        if (stream == null || stream.url().isEmpty()) {
            refuse(job, "暂无线路，请先播放视频或输入真实媒体地址");
            return;
        }
        MediaProbe probe = new MediaProbe();
        probe(job, probe::cancel, () -> probe.run(stream.url(), stream.headers()));
    }

    void probe(Job job, Runnable abort, Callable<MediaProbe.Result> sample) {
        start(job, abort, () -> sampled(sample.call()));
    }

    /**
     * @param address what the user said about the configuration's address; the page asks each time (UploadQuestion)
     * @param inUse   the address of the configuration in use, asked again when the upload begins
     */
    public void upload(Context context, AddressChoice address, Supplier<String> inUse) {
        List<LogUploader.Receiver> receivers = LogUploader.receivers();
        if (receivers.isEmpty()) {
            put(Job.UPLOAD, new State(Step.FAILED, "上传失败", "此版本未内置日志服务地址，无法上传。"));
            return;
        }
        Context app = context.getApplicationContext();
        if (!address.kept().isEmpty()) DiagnosticLog.write(app, "config_address_kept", "why=" + address.kept());
        upload(uploader -> {
            // The facts first: whatever is loaded after them, the address is the one of the configuration they tell of.
            String facts = DeviceReport.encode(app);
            return uploader.upload(DiagnosticLog.store(), receivers, facts, DeviceId.get(app), "manual", address.against(inUse.get()));
        });
    }

    void upload(Sender sender) {
        // The log is on its way: another press changes nothing (user 2026-12-23: a second tap broke the first upload off).
        if (running == Job.UPLOAD) return;
        waiting.clear();
        LogUploader uploader = new LogUploader();
        start(Job.UPLOAD, uploader::cancel, () -> uploaded(sender.send(uploader)));
        lastUpload = operation;
    }

    /**
     * Starts one operation in place of the one that ran. Whatever it ends in is reported, an Error too: the task would
     * keep it to itself, and the row would say 上传中… or 测速中… for good (Android 12 and older, 3.7.5 and 3.7.6).
     */
    private void start(Job job, Runnable abort, Callable<State> work) {
        stop();
        int token = operation;
        task = MaintenanceTasks.submit(() -> {
            State state;
            try {
                state = work.call();
            } catch (Throwable e) {
                state = failed(job, e);
            }
            State end = state;
            main.execute(() -> finish(job, token, end));
        });
        this.abort = abort;
        running = job;
        put(job, started(job));
    }

    private void finish(Job job, int token, State end) {
        // What the server has confirmed is told even when 取消 came a moment before; only a newer upload stands above it.
        boolean confirmed = job == Job.UPLOAD && end.step() == Step.DONE && token == lastUpload;
        if (token != operation && !confirmed) return;
        if (token == operation) running = null;
        put(job, end);
    }

    /**
     * Breaks off what runs and writes 已取消 to its row here and now: a cancelled task does not report, and one that
     * still waits for a thread never starts. @return what it was, null when nothing ran.
     */
    private Job stop() {
        Job ended = running;
        operation++;
        running = null;
        if (ended == null) return null;
        abort.run();
        task.cancel(true);
        put(ended, new State(Step.CANCELLED, "已取消", ended == Job.UPLOAD ? "已取消上传。\n日志还留在本机，不会丢。" : "已取消测速。"));
        return ended;
    }

    /** Says why a test is not started; the one that runs goes on, unless it is this row's own. */
    private void refuse(Job job, String why) {
        if (running == job) stop();
        put(job, new State(Step.REFUSED, "", why));
    }

    private void put(Job job, State state) {
        states.put(job, state);
        listener.changed(job);
    }

    private static State started(Job job) {
        if (job != Job.UPLOAD) return new State(Step.RUNNING, "测速中…", "正在采样真实媒体数据…");
        return new State(Step.RUNNING, "上传中…", "正在上传，传完前请别离开设置。\n想停下来，点「取消当前测速／上传」。");
    }

    private static State sampled(MediaProbe.Result data) {
        String speed = String.format(Locale.ROOT, "%.2f Mbps", data.mbps());
        return new State(Step.DONE, speed, String.format(Locale.ROOT, "%s：%s（%.2f MB/s）\n读取 %.2f MB，用时 %d ms，响应 %d ms\n仅短时吞吐样本，解码与长期稳定性未验证", data.kind(), speed, data.mbps() / 8, data.bytes() / 1_000_000.0, data.elapsedMs(), data.firstResponseMs()));
    }

    private static State uploaded(LogUploader.Sent sent) {
        if (sent.nothing()) return new State(Step.NOTHING, "没有新日志", "没有新的日志要上传。");
        String more = sent.note().isEmpty() ? "" : "\n" + sent.note();
        return new State(Step.DONE, "已上传", sent.cleared()
                ? "已上传，本机这批日志已清理。" + more + "\n反馈问题时，把下面的设备 ID 告诉我们，就能找到这份日志。"
                : "已上传。本机这批日志没删掉，下次上传会再传一遍，不影响使用。" + more, sent.reportId());
    }

    private static State failed(Job job, Throwable error) {
        // The automatic one, or the user's own that was broken off a moment ago and has not come to its end.
        if (error instanceof LogUploader.Busy) return new State(Step.BUSY, "稍后再试", "另一次日志上传还没结束，请过一会儿再点。");
        String why = LogUploader.explain(error);
        if (job != Job.UPLOAD) return new State(Step.FAILED, "测试未完成", "测试未完成：" + (own(error) ? error.getMessage() + "。" : why));
        // The day's limit is not a fault to look into: its sentence stands first.
        boolean spent = error instanceof LogUploader.Rejected rejected && rejected.status == 429;
        return new State(Step.FAILED, "上传失败", (spent ? "" : "没传上去：") + why + "\n日志还留在本机，不会丢。");
    }

    /** MediaProbe's own findings (a web page instead of media, too short a sample) are in Chinese; a library's text never is. */
    private static boolean own(Throwable error) {
        Class<?> type = error.getClass();
        if (type != IOException.class && type != InterruptedIOException.class || error.getMessage() == null) return false;
        return error.getMessage().codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN);
    }
}
