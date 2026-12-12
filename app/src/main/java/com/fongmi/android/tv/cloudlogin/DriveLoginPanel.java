package com.fongmi.android.tv.cloudlogin;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The app's face for the plugin's own login window and for the QR code it shows next (design of
 * 2026-12-12): the black theme's panel, controls and focus box. It holds no login of its own; every
 * press goes to the plugin's hidden buttons, and their texts are shown as the plugin writes them.
 */
final class DriveLoginPanel extends LinearLayout {

    interface Actions {
        void press(int index);

        void cancel();
    }

    private static final int TEXT = 0xFFF2F2F2;
    private static final int TEXT_SECONDARY = 0xFFAAAAAA;
    private static final int PANEL = 0xFF141414;
    private static final int CONTROL = 0xFF1E1E1E;
    private static final int SELECTED = 0xFF303030;

    private final float density;
    private final List<TextView> buttons = new ArrayList<>();

    private DriveLoginPanel(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        setOrientation(VERTICAL);
        setPadding(dp(20), dp(22), dp(20), dp(20));
        setBackground(rounded(PANEL, dp(16), 0, 0));
        setClipChildren(false);
        setClipToPadding(false);
    }

    /** The list: one row a drive, its login button and its switch, in the plugin's order and words. */
    static DriveLoginPanel list(Context context, List<String> labels, Actions actions, boolean cancel) {
        DriveLoginPanel panel = new DriveLoginPanel(context);
        panel.addView(panel.text("网盘登录", 30, TEXT), panel.inset(0));
        panel.addView(panel.text("选一个网盘，用它的手机 App 扫码登录", 17, TEXT_SECONDARY), panel.inset(6));
        for (int i = 0; i + 1 < labels.size(); i += 2) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(HORIZONTAL);
            row.setClipChildren(false);
            LayoutParams wide = new LayoutParams(0, LayoutParams.MATCH_PARENT, 3.2f);
            LayoutParams narrow = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            narrow.leftMargin = panel.dp(8);
            row.addView(panel.button(labels.get(i), i, actions), wide);
            row.addView(panel.button(labels.get(i + 1), i + 1, actions), narrow);
            LayoutParams params = new LayoutParams(LayoutParams.MATCH_PARENT, panel.dp(46));
            params.topMargin = panel.dp(i == 0 ? 22 : 14);
            panel.addView(row, params);
        }
        panel.addView(panel.footer(remote() ? "按确认键显示二维码 · 按返回键关闭" : "点网盘显示二维码", cancel ? actions : null));
        if (!panel.buttons.isEmpty()) panel.post(panel.buttons.get(0)::requestFocus);
        return panel;
    }

    /** The code to scan: the plugin's own picture on a white tile, with which app to scan it with. */
    static DriveLoginPanel code(Context context, View picture, int width, int height, String title, String caption, int minHeight) {
        DriveLoginPanel panel = new DriveLoginPanel(context);
        panel.setMinimumHeight(minHeight);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.addView(panel.text(title, 28, TEXT), new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        FrameLayout tile = new FrameLayout(context);
        tile.setBackground(rounded(0xFFFFFFFF, panel.dp(14), 0, 0));
        tile.setPadding(panel.dp(16), panel.dp(16), panel.dp(16), panel.dp(16));
        tile.addView(picture, new FrameLayout.LayoutParams(width, height, Gravity.CENTER));
        LayoutParams tileParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        tileParams.topMargin = panel.dp(20);
        panel.addView(tile, tileParams);
        LayoutParams captionParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        captionParams.topMargin = panel.dp(16);
        panel.addView(panel.text(caption, 17, TEXT_SECONDARY), captionParams);
        // A Space, not a View: asked how tall it would like to be, a plain View takes the whole screen.
        panel.addView(new android.widget.Space(context), new LayoutParams(1, 0, 1f));
        LayoutParams hintParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        hintParams.bottomMargin = panel.dp(10);
        panel.addView(panel.text(remote() ? "按返回键取消" : "", 15, TEXT_SECONDARY), hintParams);
        return panel;
    }

    /** The TV build is worked with a remote; an emulator or a box need not call itself a television. */
    private static boolean remote() {
        return "leanback".equals(com.fongmi.android.tv.BuildConfig.FLAVOR);
    }

    /** The plugin changed one of its buttons' texts (a login made, a drive switched on). */
    void label(int index, CharSequence value) {
        if (index < 0 || index >= buttons.size()) return;
        TextView button = buttons.get(index);
        button.setText(value);
        button.setTextColor(colors(DriveLoginWindow.lit(String.valueOf(value))));
    }

    private TextView button(String label, int index, Actions actions) {
        TextView button = text(label, 18, TEXT);
        button.setTextColor(colors(DriveLoginWindow.lit(label)));
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setClickable(true);
        button.setBackground(states(CONTROL, dp(12)));
        button.setOnClickListener(v -> actions.press(index));
        buttons.add(button);
        return button;
    }

    /** What the keys do, and 取消 when the plugin's window has one to press. */
    private View footer(String hint, Actions actions) {
        LinearLayout footer = new LinearLayout(getContext());
        footer.setOrientation(HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setMinimumHeight(dp(40));
        LayoutParams hintParams = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
        hintParams.leftMargin = dp(6);
        footer.addView(text(hint, 15, TEXT_SECONDARY), hintParams);
        if (actions != null) {
            TextView cancel = text("取消", 17, TEXT);
            cancel.setGravity(Gravity.CENTER);
            cancel.setPadding(dp(22), 0, dp(22), 0);
            cancel.setFocusable(true);
            cancel.setClickable(true);
            cancel.setBackground(states(0, dp(20)));
            cancel.setOnClickListener(v -> actions.cancel());
            footer.addView(cancel, new LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)));
        }
        LayoutParams params = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(20);
        footer.setLayoutParams(params);
        return footer;
    }

    /** Light text for what is on (已登录, 启用中) and for the focused control; grey for the rest. */
    private static ColorStateList colors(boolean lit) {
        return new ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{TEXT, lit ? TEXT : TEXT_SECONDARY});
    }

    /** Rest fill, and the selected fill with the white 2dp box when focused. */
    private Drawable states(int rest, int radius) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, rounded(SELECTED, radius, TEXT, dp(2)));
        states.addState(new int[]{android.R.attr.state_pressed}, rounded(SELECTED, radius, 0, 0));
        states.addState(new int[]{}, rounded(rest, radius, 0, 0));
        return states;
    }

    private static GradientDrawable rounded(int color, int radius, int stroke, int strokeWidth) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        if (strokeWidth > 0) drawable.setStroke(strokeWidth, stroke);
        return drawable;
    }

    /** Titles line up a little inside the rows' edge, as on the Settings page. */
    private LayoutParams inset(int top) {
        LayoutParams params = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        params.leftMargin = dp(6);
        params.topMargin = dp(top);
        return params;
    }

    private TextView text(String value, int sp, int color) {
        TextView view = new TextView(getContext());
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setSingleLine(true);
        return view;
    }

    int dp(float value) {
        return Math.round(value * density);
    }

    /** The panel's width: the design's on a TV, never wider than a phone screen less its margins. */
    static FrameLayout.LayoutParams layoutParams(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        int screen = context.getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(Math.round(594 * density), screen - Math.round(32 * density));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.CENTER;
        return params;
    }
}
