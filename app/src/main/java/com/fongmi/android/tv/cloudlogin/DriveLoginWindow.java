package com.fongmi.android.tv.cloudlogin;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inspector.WindowInspector;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.RequiresApi;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gives the plugin's own login window (its 登入自己网盘 action) and the QR code it then shows the
 * app's look (user 2026-12-12, from the design of that day).
 *
 * <p>The window is the plugin's: a title, rows of two buttons (我的夸父- 未登录 and 停用中 …) and 取消.
 * Only a window with exactly that title and those rows is touched. Its own views stay attached and
 * hidden; {@link DriveLoginPanel} shows their texts as the plugin writes them and hands every press to
 * them, so what a press does, the QR code, the waiting and the stored login all remain the plugin's.</p>
 *
 * <p>The code is a second window holding nothing but a picture. The one that appears after a drive was
 * pressed here gets a title saying which app scans it; the picture itself is the plugin's view, moved
 * onto a white tile. A window of any other make is left as it is.</p>
 *
 * <p>The code's window has no button of its own and gets none: the app cannot close the plugin's window
 * for it. A Back key handed to the window is ignored where the system delivers Back by callback, and
 * one sent through the system is refused (Android 14, 2026-12-12). The remote's Back closes it.</p>
 */
public final class DriveLoginWindow {

    static final String TITLE = "已登录+启用中(可进入和搜索自己盘)";
    private static final Pattern DRIVE = Pattern.compile("^(我的.+?)\\s*-\\s*(已登录|未登录)$");
    private static final long WATCH_MS = 8_000;
    private static final long CODE_WATCH_MS = 30_000;
    private static final int STYLED = R.id.drive_login_window_styled;

    // Main thread only.
    private static final Set<View> before = Collections.newSetFromMap(new WeakHashMap<>());
    private static boolean watching;
    private static long until;
    private static long codeUntil;
    private static String codeFor;
    private static int panelHeight;

    private DriveLoginWindow() {
    }

    /** A plugin action is about to run and may open the window; any thread. */
    public static void expect() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        App.post(() -> watch(WATCH_MS));
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static void watch(long ms) {
        until = Math.max(until, SystemClock.uptimeMillis() + ms);
        if (watching) return;
        watching = true;
        Choreographer.getInstance().postFrameCallback(FRAME);
    }

    // Runs before a new window's first traversal, so the plugin's own look is never drawn.
    private static final Choreographer.FrameCallback FRAME = new Choreographer.FrameCallback() {
        @Override
        @RequiresApi(Build.VERSION_CODES.Q)
        public void doFrame(long frameTimeNanos) {
            if (SystemClock.uptimeMillis() > until) {
                watching = false;
                codeFor = null;
                before.clear();
                return;
            }
            try {
                for (View root : WindowInspector.getGlobalWindowViews()) check(root);
            } catch (RuntimeException ignored) {
                // A window of a make not seen before keeps the plugin's look.
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    @RequiresApi(Build.VERSION_CODES.Q)
    private static void check(View root) {
        if (root.getTag(STYLED) != null || !dialog(root)) return;
        List<TextView> texts = new ArrayList<>();
        List<ImageView> pictures = new ArrayList<>();
        collect(root, texts, pictures);
        if (codeFor != null && SystemClock.uptimeMillis() < codeUntil && !before.contains(root) && texts.isEmpty() && pictures.size() == 1) {
            code(root, pictures.get(0), codeFor);
            codeFor = null;
            return;
        }
        if (texts.isEmpty() || !TITLE.equals(text(texts.get(0)))) return;
        List<TextView> buttons = new ArrayList<>();
        TextView cancel = null;
        for (TextView view : texts.subList(1, texts.size())) {
            if (!(view instanceof Button)) return;
            if (view.getId() == android.R.id.button2) cancel = view;
            else buttons.add(view);
        }
        List<String> labels = new ArrayList<>();
        for (TextView button : buttons) labels.add(text(button));
        if (!rows(labels)) return;
        list(root, buttons, labels, cancel);
    }

    /** A dialog of the app's process: not an activity's window, not a system one. */
    private static boolean dialog(View root) {
        if (!root.isAttachedToWindow() || root.getVisibility() != View.VISIBLE) return false;
        if (!(root.getLayoutParams() instanceof WindowManager.LayoutParams params)) return false;
        return params.type != WindowManager.LayoutParams.TYPE_BASE_APPLICATION && params.type < WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW;
    }

    /** Whether these are the window's buttons: a drive with its state, then its switch, row after row. */
    static boolean rows(List<String> labels) {
        if (labels.isEmpty() || labels.size() % 2 != 0) return false;
        for (int i = 0; i < labels.size(); i += 2) {
            if (!DRIVE.matcher(labels.get(i)).matches()) return false;
            if (!"启用中".equals(labels.get(i + 1)) && !"停用中".equals(labels.get(i + 1))) return false;
        }
        return true;
    }

    /** What is on is shown light: a drive logged in, a switch on. */
    static boolean lit(String label) {
        return label.endsWith("已登录") || label.equals("启用中");
    }

    /** 我的嘟嘟 out of 我的嘟嘟- 未登录. */
    static String name(String label) {
        Matcher matcher = DRIVE.matcher(label);
        return matcher.matches() ? matcher.group(1) : label;
    }

    /** Which phone app scans that drive's code, under the plugin's names for its drives. */
    static String scanWith(String label) {
        if (label.contains("夸父") || label.contains("夸克")) return "用夸克 App 扫码";
        if (label.contains("优汐") || label.toLowerCase(java.util.Locale.ROOT).contains("uc")) return "用 UC 浏览器 App 扫码";
        if (label.contains("嘟嘟") || label.contains("百度")) return "用百度网盘 App 扫码";
        if (label.contains("阿狸") || label.contains("阿里")) return "用阿里云盘 App 扫码";
        return "用手机扫码登录";
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static void list(View root, List<TextView> buttons, List<String> labels, TextView cancel) {
        ViewGroup content = root.findViewById(android.R.id.content);
        if (content == null) return;
        root.setTag(STYLED, Boolean.TRUE);
        DriveLoginPanel panel = DriveLoginPanel.list(root.getContext(), labels, new DriveLoginPanel.Actions() {
            @Override
            public void press(int index) {
                TextView button = buttons.get(index);
                if (index % 2 == 0) expectCode(text(button));
                button.performClick();
            }

            @Override
            public void cancel() {
                if (cancel != null) cancel.performClick();
            }
        }, cancel != null);
        for (int i = 0; i < buttons.size(); i++) {
            int index = i;
            buttons.get(i).addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    panel.label(index, s.toString().trim());
                }
            });
        }
        panel.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> panelHeight = b - t);
        show(root, content, panel, 0.75f);
        DiagnosticLog.write(App.get(), "drive_login_window", "styled=list rows=" + labels.size() / 2);
    }

    /** A drive was pressed: the next new window holding only a picture is its code. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private static void expectCode(String label) {
        codeFor = label;
        codeUntil = SystemClock.uptimeMillis() + CODE_WATCH_MS;
        before.clear();
        before.addAll(WindowInspector.getGlobalWindowViews());
        watch(CODE_WATCH_MS);
    }

    private static void code(View root, ImageView picture, String label) {
        ViewGroup content = root.findViewById(android.R.id.content);
        if (content == null || !(picture.getParent() instanceof ViewGroup parent)) return;
        root.setTag(STYLED, Boolean.TRUE);
        Context context = root.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        ViewGroup.LayoutParams own = picture.getLayoutParams();
        int side = Math.round(176 * density);
        int width = own != null && own.width > 0 ? own.width : side;
        int height = own != null && own.height > 0 ? own.height : side;
        parent.removeView(picture);
        DriveLoginPanel panel = DriveLoginPanel.code(context, picture, width, height, scanWith(label), name(label) + " · 手机上确认登录后稍等片刻", panelHeight);
        show(root, content, panel, 0.75f);
        DiagnosticLog.write(App.get(), "drive_login_window", "styled=code");
    }

    /** The plugin's content stays in the window, hidden; the panel takes its place and the window its width. */
    private static void show(View root, ViewGroup content, DriveLoginPanel panel, float dim) {
        for (int i = 0; i < content.getChildCount(); i++) content.getChildAt(i).setVisibility(View.GONE);
        FrameLayout.LayoutParams size = DriveLoginPanel.layoutParams(root.getContext());
        content.addView(panel, size);
        root.setBackground(new ColorDrawable(Color.TRANSPARENT));
        root.setPadding(0, 0, 0, 0);
        if (root.getLayoutParams() instanceof WindowManager.LayoutParams params) {
            params.width = size.width;
            params.dimAmount = dim;
            WindowManager manager = (WindowManager) root.getContext().getSystemService(Context.WINDOW_SERVICE);
            if (manager != null) manager.updateViewLayout(root, params);
        }
    }

    private static String text(TextView view) {
        return view.getText() == null ? "" : view.getText().toString().trim();
    }

    /** Visible texts that say something and visible pictures, in layout order. */
    private static void collect(View view, List<TextView> texts, List<ImageView> pictures) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view instanceof TextView textView) {
            if (!text(textView).isEmpty()) texts.add(textView);
        } else if (view instanceof ImageView picture) {
            pictures.add(picture);
        }
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), texts, pictures);
    }
}
