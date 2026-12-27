package com.fongmi.android.tv.maintenance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.diagnostics.MediaProbe;
import com.fongmi.android.tv.diagnostics.RingLog;
import com.fongmi.android.tv.maintenance.DiagnosticsRunner.Job;
import com.fongmi.android.tv.maintenance.DiagnosticsRunner.State;
import com.fongmi.android.tv.maintenance.DiagnosticsRunner.Step;

import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** The upload and the two speed tests, each with its own state (user 2026-12-23). The test's thread stands for the main one. */
public class DiagnosticsRunnerTest {

    private static final MediaProbe.Result SAMPLE = new MediaProbe.Result(8_000_000, 5_000, 120, "HLS 分片");
    private static final LogUploader.Sent SENT = new LogUploader.Sent("b978f0fc-6c1d-4e0a-9f52-1d7c0a3be845", true);

    /** What was posted to the main thread and has not run there yet. */
    private final BlockingQueue<Runnable> posted = new LinkedBlockingQueue<>();
    private final List<Job> changes = new ArrayList<>();
    private final List<Held> holds = new ArrayList<>();
    private final DiagnosticsRunner runner = new DiagnosticsRunner(changes::add, posted::add);

    /** The two threads are shared: a test that failed must not keep them from the next one. */
    @After
    public void letGo() {
        holds.forEach(Held::go);
    }

    private Held held() {
        Held held = new Held();
        holds.add(held);
        return held;
    }

    /** Work that goes on until it is let go, whatever breaks it off: what a server has confirmed cannot be taken back. */
    private static final class Held {

        private final CountDownLatch begun = new CountDownLatch(1);
        private final CountDownLatch free = new CountDownLatch(1);

        <T> T hold(T result) {
            begun.countDown();
            while (true) {
                try {
                    if (free.await(20, TimeUnit.SECONDS)) return result;
                    throw new AssertionError("never let go");
                } catch (InterruptedException ignored) {
                    // Cancelled: the work itself does not notice.
                }
            }
        }

        void begun() throws InterruptedException {
            assertTrue(begun.await(10, TimeUnit.SECONDS));
        }

        void go() {
            free.countDown();
        }
    }

    /** The next answer reaches the main thread. */
    private void deliver() throws InterruptedException {
        arrived().run();
    }

    private Runnable arrived() throws InterruptedException {
        Runnable answer = posted.poll(10, TimeUnit.SECONDS);
        assertNotNull("the task never answered", answer);
        return answer;
    }

    private void assertState(Job job, Step step, String word, String text) {
        assertEquals(new State(step, word, text, ""), runner.state(job));
    }

    private void assertUploaded(String report) {
        State state = runner.state(Job.UPLOAD);
        assertEquals(Step.DONE, state.step());
        assertEquals("已上传", state.word());
        assertEquals("已上传，本机这批日志已清理。\n反馈问题时，把下面的设备 ID 告诉我们，就能找到这份日志。", state.text());
        assertEquals(report, state.report());
    }

    private static RingLog ring() throws IOException {
        RingLog ring = new RingLog(Files.createTempDirectory("runner-test").toFile(), 4096);
        ring.append("kept");
        return ring;
    }

    @Test
    public void eachRowStandsAtItsOwnState() throws Exception {
        for (Job job : Job.values()) assertState(job, Step.IDLE, "", "");
        try (LogUploadTest.OneShot server = new LogUploadTest.OneShot(200)) {
            RingLog ring = ring();
            runner.upload(uploader -> uploader.upload(ring, server.url()));
            assertState(Job.UPLOAD, Step.RUNNING, "上传中…", "正在上传，传完前请别离开设置。\n想停下来，点「取消当前测速／上传」。");
            deliver();
        }
        assertUploaded("test-report");
        runner.probe(Job.TYPED, () -> {}, () -> SAMPLE);
        assertState(Job.TYPED, Step.RUNNING, "测速中…", "正在采样真实媒体数据…");
        deliver();
        assertState(Job.TYPED, Step.DONE, "12.80 Mbps", "HLS 分片：12.80 Mbps（1.60 MB/s）\n读取 8.00 MB，用时 5000 ms，响应 120 ms\n仅短时吞吐样本，解码与长期稳定性未验证");
        assertState(Job.LAST_LINE, Step.IDLE, "", "");
        assertUploaded("test-report");
        assertEquals(List.of(Job.UPLOAD, Job.UPLOAD, Job.TYPED, Job.TYPED), changes);
    }

    @Test
    public void anUploadIsLeftToFinish() throws Exception {
        Held held = held();
        AtomicInteger sent = new AtomicInteger();
        DiagnosticsRunner.Sender sender = uploader -> {
            sent.incrementAndGet();
            return held.hold(SENT);
        };
        runner.upload(sender);
        held.begun();
        changes.clear();
        // Pressed again, it changes nothing at all.
        runner.upload(sender);
        assertEquals(List.of(), changes);
        // A test does not break it off either, and says why it does not start.
        runner.probe(true, null);
        runner.probe(false, "http://127.0.0.1/a.mp4");
        assertState(Job.LAST_LINE, Step.REFUSED, "", "日志正在上传，传完再测");
        assertState(Job.TYPED, Step.REFUSED, "", "日志正在上传，传完再测");
        assertEquals("上传中…", runner.state(Job.UPLOAD).word());
        held.go();
        deliver();
        assertUploaded(SENT.reportId());
        assertEquals(1, sent.get());
        // 传完再测 has gone with the upload.
        assertState(Job.LAST_LINE, Step.IDLE, "", "");
        assertState(Job.TYPED, Step.IDLE, "", "");
    }

    @Test
    public void whatATestMeasuredIsSeenAgainAfterTheUploadItWasPressedIn() throws Exception {
        runner.probe(Job.TYPED, () -> {}, () -> SAMPLE);
        deliver();
        State measured = runner.state(Job.TYPED);
        Held first = held(), second = held();
        runner.upload(uploader -> first.hold(SENT));
        assertEquals("not pressed: it stands as it was", measured, runner.state(Job.TYPED));
        changes.clear();
        runner.probe(false, "http://127.0.0.1/a.mp4");
        assertState(Job.TYPED, Step.REFUSED, "", "日志正在上传，传完再测");
        assertEquals(List.of(Job.TYPED), changes);
        first.go();
        deliver();
        assertEquals(measured, runner.state(Job.TYPED));
        // The next upload is not the one it was pressed in.
        runner.upload(uploader -> second.hold(SENT));
        assertEquals(measured, runner.state(Job.TYPED));
        second.go();
        deliver();
    }

    @Test
    public void aTestGivesWayToWhateverIsStartedNext() throws Exception {
        Held first = held(), second = held();
        AtomicInteger aborted = new AtomicInteger();
        runner.probe(Job.LAST_LINE, aborted::incrementAndGet, () -> first.hold(SAMPLE));
        first.begun();
        runner.probe(Job.TYPED, aborted::incrementAndGet, () -> second.hold(SAMPLE));
        second.begun();
        assertState(Job.LAST_LINE, Step.CANCELLED, "已取消", "已取消测速。");
        assertEquals("测速中…", runner.state(Job.TYPED).word());
        // Both threads are taken, so the upload waits for one of the two to come back.
        runner.upload(uploader -> SENT);
        assertState(Job.TYPED, Step.CANCELLED, "已取消", "已取消测速。");
        assertEquals("上传中…", runner.state(Job.UPLOAD).word());
        assertEquals(2, aborted.get());
        first.go();
        second.go();
        for (int i = 0; i < 3; i++) deliver();
        // The two broken off answered as well, and were not listened to.
        assertEquals("已取消", runner.state(Job.LAST_LINE).word());
        assertEquals("已取消", runner.state(Job.TYPED).word());
        assertUploaded(SENT.reportId());
    }

    @Test
    public void pressedAgainATestStartsOver() throws Exception {
        Held old = held();
        runner.probe(Job.TYPED, () -> {}, () -> old.hold(SAMPLE));
        old.begun();
        runner.probe(Job.TYPED, () -> {}, () -> new MediaProbe.Result(1_000_000, 1_000, 10, "HLS 分片"));
        assertEquals("测速中…", runner.state(Job.TYPED).word());
        deliver();
        assertEquals("8.00 Mbps", runner.state(Job.TYPED).word());
        old.go();
        deliver();
        assertEquals("8.00 Mbps", runner.state(Job.TYPED).word());
    }

    @Test
    public void cancelMarksOnlyTheRowItEnded() throws Exception {
        runner.upload(uploader -> SENT);
        deliver();
        Held held = held();
        runner.probe(Job.TYPED, () -> {}, () -> held.hold(SAMPLE));
        held.begun();
        changes.clear();
        assertEquals("已取消测速。", runner.cancel());
        assertState(Job.TYPED, Step.CANCELLED, "已取消", "已取消测速。");
        assertUploaded(SENT.reportId());
        assertState(Job.LAST_LINE, Step.IDLE, "", "");
        assertEquals(List.of(Job.TYPED), changes);
        // Nothing runs any more: it says so and leaves every row as it is.
        assertEquals("没有正在进行的测速或上传", runner.cancel());
        assertEquals(List.of(Job.TYPED), changes);
        held.go();
        deliver();
        assertEquals("已取消", runner.state(Job.TYPED).word());
    }

    /** A task cancelled before a thread took it never runs, so it can report nothing. */
    @Test
    public void anUploadStillWaitingForAThreadIsMarkedCancelledToo() throws Exception {
        Held one = held(), two = held();
        MaintenanceTasks.execute(() -> one.hold(null));
        MaintenanceTasks.execute(() -> two.hold(null));
        one.begun();
        two.begun();
        AtomicInteger sent = new AtomicInteger();
        runner.upload(uploader -> {
            sent.incrementAndGet();
            return SENT;
        });
        assertEquals("已取消上传。\n日志还留在本机，不会丢。", runner.cancel());
        assertState(Job.UPLOAD, Step.CANCELLED, "已取消", "已取消上传。\n日志还留在本机，不会丢。");
        one.go();
        two.go();
        // Something started afterwards runs, the one before it did not.
        runner.probe(Job.TYPED, () -> {}, () -> SAMPLE);
        deliver();
        assertEquals("12.80 Mbps", runner.state(Job.TYPED).word());
        assertEquals(0, sent.get());
        assertEquals("已取消", runner.state(Job.UPLOAD).word());
    }

    /** The receipt is here and on its way to the main thread when 取消 is pressed: the log is up and has its number. */
    @Test
    public void whatTheServerConfirmedIsToldAfterACancelToo() throws Exception {
        runner.upload(uploader -> SENT);
        Runnable receipt = arrived();
        runner.cancel();
        assertEquals("已取消", runner.state(Job.UPLOAD).word());
        Held held = held();
        runner.probe(Job.TYPED, () -> {}, () -> held.hold(SAMPLE));
        held.begun();
        receipt.run();
        assertUploaded(SENT.reportId());
        // The test started in between is not touched by it, and can still be cancelled.
        assertEquals("测速中…", runner.state(Job.TYPED).word());
        assertEquals("已取消测速。", runner.cancel());
        assertUploaded(SENT.reportId());
        held.go();
        deliver();
    }

    @Test
    public void onlyANewerUploadStandsAboveAConfirmedOne() throws Exception {
        runner.upload(uploader -> SENT);
        Runnable receipt = arrived();
        runner.cancel();
        Held held = held();
        runner.upload(uploader -> held.hold(new LogUploader.Sent("the-newer-one", true)));
        receipt.run();
        assertEquals("上传中…", runner.state(Job.UPLOAD).word());
        held.go();
        deliver();
        assertUploaded("the-newer-one");
    }

    @Test
    public void whatEndsBadlyAfterACancelIsNotTold() throws Exception {
        runner.upload(uploader -> {
            throw new IOException("Canceled");
        });
        Runnable failure = arrived();
        runner.cancel();
        failure.run();
        assertEquals("已取消", runner.state(Job.UPLOAD).word());
    }

    /** An Error of a test was kept by the task, and the page said 正在采样 for good. */
    @Test
    public void whateverATaskEndsInItsRowSaysSo() throws Exception {
        Throwable[] ends = {new NoSuchMethodError("No virtual method x"), new OutOfMemoryError("Failed to allocate a 16 byte allocation"),
                new IllegalArgumentException("Unexpected char 0x4e2d at 5 in Cookie value: 中文"), new NullPointerException(),
                new IOException(), new IOException("Snapshot expired; retry with current logs"), new UnknownHostException("cdn.example.com")};
        for (Throwable end : ends) {
            runner.probe(Job.LAST_LINE, () -> {}, () -> sneak(end));
            deliver();
            State test = runner.state(Job.LAST_LINE);
            assertEquals(Step.FAILED, test.step());
            assertEquals("测试未完成", test.word());
            assertPlain(test.text(), end);
            assertTrue(test.text(), test.text().startsWith("测试未完成："));
            runner.upload(uploader -> sneak(end));
            deliver();
            State upload = runner.state(Job.UPLOAD);
            assertEquals(Step.FAILED, upload.step());
            assertEquals("上传失败", upload.word());
            assertPlain(upload.text(), end);
            assertTrue(upload.text(), upload.text().matches("没传上去：.+。\n日志还留在本机，不会丢。"));
            // The same words for both.
            assertEquals(test.text().substring("测试未完成：".length()), upload.text().substring("没传上去：".length(), upload.text().indexOf('\n')));
            assertEquals("没有正在进行的测速或上传", runner.cancel());
        }
    }

    private static void assertPlain(String text, Throwable end) {
        assertFalse(text, text.contains("null"));
        if (end.getMessage() != null) assertFalse(text, text.contains(end.getMessage()));
        // Of a fault of the app its class is named, and nothing else is in English.
        assertTrue(text, text.replace("（" + end.getClass().getSimpleName() + "）", "").matches("[^A-Za-z]+"));
    }

    private static <T, E extends Throwable> T sneak(Throwable error) throws E {
        @SuppressWarnings("unchecked") E thrown = (E) error;
        throw thrown;
    }

    @Test
    public void theEndsThatAreNoFailureHaveTheirOwnWords() throws Exception {
        runner.upload(uploader -> {
            throw new LogUploader.Busy();
        });
        deliver();
        // True of the automatic upload and of one's own that was broken off and has not come to its end.
        assertState(Job.UPLOAD, Step.BUSY, "稍后再试", "另一次日志上传还没结束，请过一会儿再点。");
        runner.upload(uploader -> new LogUploader.Sent("", true));
        deliver();
        assertState(Job.UPLOAD, Step.NOTHING, "没有新日志", "没有新的日志要上传。");
        // The server has it and the copy here could not be deleted: uploaded all the same, with its number.
        runner.upload(uploader -> new LogUploader.Sent(SENT.reportId(), false));
        deliver();
        assertEquals(new State(Step.DONE, "已上传", "已上传。本机这批日志没删掉，下次上传会再传一遍，不影响使用。", SENT.reportId()), runner.state(Job.UPLOAD));
    }

    /** What became of the configuration's address stands above what a report is found by. */
    @Test
    public void theResultSaysWhetherTheAddressWentAlong() throws Exception {
        String done = "已上传，本机这批日志已清理。\n", find = "反馈问题时，把下面的设备 ID 告诉我们，就能找到这份日志。";
        AddressChoice shown = AddressChoice.of("http://www.example.com/tv.json");
        assertEquals(done + "配置地址也一起发给作者了。\n" + find, uploaded(shown.attached(), true));
        assertEquals(done + find, uploaded(shown, true));
        assertEquals(done + "配置地址里可能带有个人口令，没有附上。\n" + find, uploaded(AddressChoice.of("http://www.example.com/tv?key=1"), true));
        assertEquals(done + "配置已经换了，没有附上地址。\n" + find, uploaded(shown.attached().against("http://www.example.com/other.json"), true));
        assertEquals("已上传。本机这批日志没删掉，下次上传会再传一遍，不影响使用。\n配置地址也一起发给作者了。", uploaded(shown.attached(), false));
        // Nothing was sent, so nothing went along.
        runner.upload(uploader -> new LogUploader.Sent("", true));
        deliver();
        assertState(Job.UPLOAD, Step.NOTHING, "没有新日志", "没有新的日志要上传。");
    }

    private String uploaded(AddressChoice choice, boolean cleared) throws Exception {
        runner.upload(uploader -> new LogUploader.Sent(SENT.reportId(), cleared, choice.note()));
        deliver();
        return runner.state(Job.UPLOAD).text();
    }

    @Test
    public void aRefusalKeepsItsBracketAndTheDaysLimitComesFirst() throws Exception {
        runner.upload(uploader -> {
            throw new LogUploader.Rejected(400, "Checksum mismatch");
        });
        deliver();
        assertState(Job.UPLOAD, Step.FAILED, "上传失败", "没传上去：服务器没有收下这批日志（HTTP 400 Checksum mismatch）。\n日志还留在本机，不会丢。");
        runner.upload(uploader -> {
            throw new LogUploader.Rejected(429, "Daily limit reached");
        });
        deliver();
        assertState(Job.UPLOAD, Step.FAILED, "上传失败", "今天的上传次数用完了（HTTP 429 Daily limit reached），请过一天再传。\n日志还留在本机，不会丢。");
    }

    @Test
    public void aTestWithoutAnAddressIsNotStarted() throws Exception {
        runner.probe(false, "  ");
        assertState(Job.TYPED, Step.REFUSED, "", "暂无线路，请先播放视频或输入真实媒体地址");
        runner.probe(false, null);
        assertState(Job.TYPED, Step.REFUSED, "", "暂无线路，请先播放视频或输入真实媒体地址");
        // The other test goes on when this one is refused; its own is broken off, or its answer would come over the refusal.
        Held held = held();
        runner.probe(Job.LAST_LINE, () -> {}, () -> held.hold(SAMPLE));
        runner.probe(false, "");
        assertEquals("测速中…", runner.state(Job.LAST_LINE).word());
        held.go();
        deliver();
        assertEquals("12.80 Mbps", runner.state(Job.LAST_LINE).word());
        Held own = held();
        runner.probe(Job.TYPED, () -> {}, () -> own.hold(SAMPLE));
        own.begun();
        runner.probe(false, "");
        own.go();
        deliver();
        assertEquals(Step.REFUSED, runner.state(Job.TYPED).step());
    }

    /** MediaProbe itself, against a server that has nothing, one that answers with a page, and none at all. */
    @Test
    public void whatTheProbeFoundWrongIsSaidInItsOwnWords() throws Exception {
        assertEquals("测试未完成：服务器没有给出媒体（HTTP 404）。", typed("404 Not Found", ""));
        assertEquals("测试未完成：收到网页／配置或 DASH 清单，不能当作媒体速率。", typed("200 OK", "<html></html>"));
        runner.probe(false, "ftp://example.com/a.mp4");
        deliver();
        assertEquals("测试未完成：仅支持 HTTP/HTTPS 媒体地址。", runner.state(Job.TYPED).text());
        int closed;
        try (ServerSocket gone = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            closed = gone.getLocalPort();
        }
        runner.probe(false, "http://127.0.0.1:" + closed + "/a.mp4");
        deliver();
        assertState(Job.TYPED, Step.FAILED, "测试未完成", "测试未完成：连不上服务器，请检查网络后再点一次。");
    }

    private String typed(String status, String body) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            Thread worker = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    InputStream in = socket.getInputStream();
                    int ends = 0;
                    for (int b; ends < 4 && (b = in.read()) >= 0; ) ends = b == '\r' || b == '\n' ? ends + 1 : 0;
                    socket.getOutputStream().write(("HTTP/1.1 " + status + "\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body).getBytes(StandardCharsets.US_ASCII));
                } catch (IOException ignored) {
                    // The assertion on the answer says what is missing.
                }
            });
            worker.setDaemon(true);
            worker.start();
            runner.probe(false, " http://127.0.0.1:" + server.getLocalPort() + "/a.mp4 ");
            deliver();
            assertEquals(Step.FAILED, runner.state(Job.TYPED).step());
            return runner.state(Job.TYPED).text();
        }
    }

    @Test
    public void nothingIsPostedForWhatNeverRan() {
        assertEquals("没有正在进行的测速或上传", runner.cancel());
        assertEquals(List.of(), changes);
        assertNull(posted.poll());
    }
}
