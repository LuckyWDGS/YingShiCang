package com.fongmi.android.tv.ui.activity;

import android.os.Bundle;
import android.graphics.Color;
import android.view.View;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.Updater;
import com.fongmi.android.tv.diagnostics.*;
import com.fongmi.android.tv.maintenance.*;
import com.fongmi.android.tv.maintenance.MaintenanceTasks;
import java.util.*;
import java.util.concurrent.Future;

/**
 * Shared D-pad and touch accessible diagnostics using actual device state. On the TV it is drawn in the black
 * cinema theme with the white focus box (user 2026-12-06), and leaves out what Settings has itself: 最高画质优先 is
 * under 播放, 版本更新 under 关于与更新, and Back is the remote's key.
 */
public class MaintenanceActivity extends AppCompatActivity {
    private static final boolean TV = "leanback".equals(BuildConfig.FLAVOR);
    private LinearLayout content;
    private TextView result, usage, uploadStatus;
    private EditText mediaUrl;
    private Future<?> task;
    private MediaProbe probe;
    private LogUploader uploader;
    private int operation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (TV) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true); scroll.setBackgroundColor(TV ? 0xFF080808 : Color.rgb(16,23,32));
        // A focusable scroll container takes the first key press and shows no focus box.
        if (TV) scroll.setFocusable(false);
        content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(TV ? 28 : 24); content.setPadding(padding,padding,padding,padding); scroll.addView(content);
        setContentView(scroll);
        label("日志上传与诊断", 28);
        label("影视仓+ " + BuildConfig.VERSION_NAME + " · " + BuildConfig.FLAVOR, 15);
        usage = label("", 16); refreshUsage();
        label("日志上传", 22);
        label("遇到问题时上传诊断日志和设备信息（型号、系统、解码能力），不含账号、播放地址或片名。",14);
        label("本机设备 ID：" + DeviceId.get(this) + "（反馈问题时一并告诉开发者）",16);
        // The receiver is built into the release; users never type or change it.
        Button upload = button("上传日志", v -> startUpload());
        if (TV) upload.post(upload::requestFocus);
        uploadStatus = label("仅在服务器确认保存后清除该批日志，上传期间的新日志保留；未配置服务时不会上传。应用崩溃后，下次启动会自动上传一次。",14);
        label("播放诊断", 22);
        if (!TV) {
            Switch quality = new Switch(this);
            quality.setText("最高画质优先（默认开启，关闭后自动适应网速）");
            quality.setTextColor(Color.WHITE);
            quality.setChecked(com.fongmi.android.tv.setting.PlayerSetting.isHighestQualityPreferred());
            quality.setOnCheckedChangeListener((button, checked) -> {
                com.fongmi.android.tv.setting.PlayerSetting.putHighestQualityPreferred(checked);
                show("画质策略已保存，下次打开播放器生效；固定码率视频无法自动降档");
            });
            content.addView(quality);
        }
        PlaybackHealth.Summary summary = PlaybackHealth.lastSummary();
        label(summary == null ? "暂无播放样本。实际播放后可查看就绪与缓冲记录。"
                : "就绪耗时：" + summary.startupMs() + " ms · 播放：" + summary.playedMs()/1000 + " s · 重缓冲：" + summary.bufferedMs()/1000 + " s · " + summary.buffers() + " 次\n错误：" + summary.error(), 16);
        mediaUrl = input("可选：输入 HTTP/HTTPS 媒体地址", "");
        Button previous = button("测试上次播放的线路", v -> startProbe(true));
        Button typed = button("测试输入的媒体地址", v -> startProbe(false));
        label("快速测试最多约 9MB / 30 秒。仅显示短时媒体吞吐，不代表解码成功或长期稳定；请退出播放器后测试。",14);
        if (!TV) {
            label("应用更新", 22);
            label("只从 GitHub Releases 检查最新正式版，自动选择适合设备的安装包。",14);
            button("检查更新", v -> Updater.create().force().start(this));
        }
        Button stop = button("取消当前测速／上传", v -> { cancel(); show("操作已取消；未确认的日志保留"); });
        // Down from 上传日志 went past the address field (LDPlayer 2026-12-06; Up reached it), so the order is said outright.
        if (TV) order(upload, mediaUrl, previous, typed, stop);
        result = label("就绪",16);
        if (!TV) button("返回", v -> finish());
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView label(String text, int size) {
        TextView view = new TextView(this); view.setText(text); view.setTextSize(size);
        // On the TV: headings and facts in the theme's text colour, the smaller explanations in its secondary one.
        view.setTextColor(!TV ? Color.rgb(228,239,242) : size <= 14 ? 0xFFAAAAAA : 0xFFF2F2F2);
        view.setPadding(0,dp(10),0,dp(8)); content.addView(view); return view;
    }
    private EditText input(String hint, String text) {
        EditText view = new EditText(this); view.setHint(hint); view.setText(text); view.setTextColor(Color.WHITE);
        view.setHintTextColor(Color.LTGRAY); view.setSingleLine(true); view.setInputType(17);
        if (TV) { view.setTextSize(16); view.setHintTextColor(0xFFAAAAAA); view.setBackground(box()); view.setPadding(dp(18),dp(12),dp(18),dp(12)); }
        content.addView(view, row()); return view;
    }
    private Button button(String text, View.OnClickListener action) {
        Button view = new Button(this); view.setText(text); view.setAllCaps(false);
        view.setTextColor(Color.WHITE);
        if (TV) {
            view.setTextColor(0xFFF2F2F2); view.setTextSize(16); view.setBackground(box()); view.setStateListAnimator(null);
            view.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
            view.setMinHeight(dp(46)); view.setMinimumHeight(dp(46)); view.setPadding(dp(18),0,dp(18),0);
        } else view.setBackgroundTintList(new android.content.res.ColorStateList(
                new int[][]{new int[]{android.R.attr.state_focused},new int[]{}},
                new int[]{Color.rgb(30,104,91),Color.rgb(37,51,66)}));
        view.setFocusable(true); view.setOnClickListener(action); content.addView(view, row()); return view;
    }
    /** The settings rows' look: #1E1E1E, and #303030 with a white 2dp outline when focused. */
    private android.graphics.drawable.Drawable box() {
        android.graphics.drawable.GradientDrawable focused = new android.graphics.drawable.GradientDrawable();
        focused.setColor(0xFF303030); focused.setCornerRadius(dp(12)); focused.setStroke(dp(2), 0xFFF2F2F2);
        android.graphics.drawable.GradientDrawable resting = new android.graphics.drawable.GradientDrawable();
        resting.setColor(0xFF1E1E1E); resting.setCornerRadius(dp(12));
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, resting);
        return states;
    }
    private void order(View... views) {
        for (View view : views) view.setId(View.generateViewId());
        for (int i = 0; i < views.length; i++) {
            views[i].setNextFocusUpId(views[Math.max(0, i - 1)].getId());
            views[i].setNextFocusDownId(views[Math.min(views.length - 1, i + 1)].getId());
        }
    }
    private LinearLayout.LayoutParams row() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        if (TV) params.setMargins(0, dp(3), 0, dp(3));
        return params;
    }
    private void show(String message) {
        if (!isFinishing() && !isDestroyed()) { result.setText(message); refreshUsage(); }
    }
    private void showUpload(String message) {
        show(message);
        if (!isFinishing() && !isDestroyed()) uploadStatus.setText(message);
    }
    private void refreshUsage() { usage.setText(String.format(Locale.ROOT,"日志占用 %.3f MB / 10 MB · 满后自动淘汰最旧记录",DiagnosticLog.size(this)/1_000_000.0)); }
    private void cancel() {
        operation++;
        if (probe != null) probe.cancel();
        if (uploader != null) uploader.cancel();
        if (task != null) task.cancel(true);
    }
    private void startProbe(boolean previous) {
        if (PlaybackHealth.active()) { show("请先退出播放器，避免测速争抢播放带宽"); return; }
        PlaybackHealth.Stream stream = previous ? PlaybackHealth.lastStream() : new PlaybackHealth.Stream(mediaUrl.getText().toString().trim(),Map.of());
        if (stream == null || stream.url().isEmpty()) { show("暂无线路，请先播放视频或输入真实媒体地址"); return; }
        cancel(); int token = operation; probe = new MediaProbe(); MediaProbe current = probe; show("正在采样真实媒体数据…");
        task = MaintenanceTasks.submit(() -> {
            try {
                MediaProbe.Result data = current.run(stream.url(),stream.headers());
                App.post(() -> { if (token==operation) show(String.format(Locale.ROOT,"%s：%.2f Mbps（%.2f MB/s）\n读取 %.2f MB，用时 %d ms，响应 %d ms\n仅短时吞吐样本，解码与长期稳定性未验证",data.kind(),data.mbps(),data.mbps()/8,data.bytes()/1_000_000.0,data.elapsedMs(),data.firstResponseMs())); });
            } catch (Exception e) { App.post(() -> { if (token==operation) show("测试未完成："+e.getMessage()); }); }
        });
    }
    private void startUpload() {
        String endpoint = ServiceSettings.logsUrl();
        if (endpoint.isEmpty()) { showUpload("此版本未内置日志服务地址，无法上传。"); return; }
        cancel(); int token = operation; uploader = new LogUploader(); LogUploader current = uploader; showUpload("正在上传日志，等待服务器保存回执…");
        android.content.Context app = getApplicationContext();
        task = MaintenanceTasks.submit(() -> {
            try { String receipt=current.upload(DiagnosticLog.store(),endpoint,DeviceReport.encode(app),DeviceId.get(app)); App.post(() -> { if(token==operation)showUpload(receipt); }); }
            catch(Exception e) { App.post(() -> { if(token==operation)showUpload("未完成上传／清理："+e.getMessage()); }); }
        });
    }
    @Override protected void onDestroy() { cancel(); super.onDestroy(); }
}
