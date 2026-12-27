package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDialog;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.impl.ConfigListener;
import com.fongmi.android.tv.source.Catalog;
import com.fongmi.android.tv.source.CatalogBook;
import com.fongmi.android.tv.source.CatalogFetch;
import com.fongmi.android.tv.source.CatalogStore;
import com.fongmi.android.tv.source.SourceManager;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Task;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 线路. Without a catalog: the lines added by hand, one list. With catalogs (#57, user 2026-12-15): two columns, the
 * stores on the left (手动添加 first, then each catalog's stores in its order) and the focused store's lines on the
 * right. Focus resting 250ms on a store shows its lines, reading them the first time; only OK on a line switches.
 * A line that fails leaves the one in use as it was, and focus stays on it so the next one is a key away.
 */
public class SourceLineDialog extends DialogFragment {

    private static final String TAG = "source-lines";
    private static final String MANUAL = "manual";
    private static final long SHOW_DELAY_MS = 250;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Set<String> reading = new HashSet<>();
    private LinearLayout stores, lines, root;
    private ScrollView storeScroll, lineScroll;
    private TextView status, count, add, refresh, remove, close;
    private CatalogBook book;
    /** CatalogStore.VOD, or LIVE for the live addresses (直播线路, 2026-12-17). */
    private int type = CatalogStore.VOD;
    /** MANUAL, or the subscription address and the store address joined by a newline. */
    private String selected = MANUAL;
    private String pendingMessage;
    private boolean busy;
    /** Busy with a switch that SourceManager knows of, not with a live line or a catalog. */
    private boolean switching;
    private boolean started;
    private Runnable pendingShow;

    public static void showOn(FragmentActivity activity) {
        showOn(activity, null, null);
    }

    /** Opens on a catalog's store (the one with its first line) with a message, after a catalog's first line failed. */
    public static void showOn(FragmentActivity activity, String subscription, String message) {
        show(activity, CatalogStore.VOD, subscription, message);
    }

    /** The live addresses: the hand-added ones and the live catalogs. */
    public static void showLive(FragmentActivity activity) {
        showLive(activity, null, null);
    }

    public static void showLive(FragmentActivity activity, String subscription, String message) {
        show(activity, CatalogStore.LIVE, subscription, message);
    }

    private static void show(FragmentActivity activity, int type, String subscription, String message) {
        if (activity.getSupportFragmentManager().findFragmentByTag(TAG) != null) return;
        SourceLineDialog dialog = new SourceLineDialog();
        Bundle args = new Bundle();
        args.putInt("type", type);
        args.putString("subscription", subscription);
        args.putString("message", message);
        dialog.setArguments(args);
        dialog.show(activity.getSupportFragmentManager(), TAG);
    }

    private boolean live() {
        return type == CatalogStore.LIVE;
    }

    /** The address in use: VOD's, or the live one. */
    private String currentUrl() {
        return live() ? LiveConfig.getUrl() : VodConfig.getUrl();
    }

    private int dp(int value) {
        return ResUtil.dp2px(value);
    }

    private int color(int id) {
        return ResUtil.getColor(id);
    }

    private TextView text(String title, int size, int color) {
        TextView view = new TextView(requireContext());
        view.setText(title);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private TextView button(String title, int size) {
        TextView view = text(title, size, color(R.color.tv_theme_text));
        view.setGravity(Gravity.CENTER);
        view.setFocusable(true);
        view.setFocusableInTouchMode(false);
        view.setBackgroundResource(R.drawable.source_field);
        return view;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle state) {
        Bundle args = getArguments();
        type = args == null ? CatalogStore.VOD : args.getInt("type", CatalogStore.VOD);
        AppCompatDialog dialog = new AppCompatDialog(requireContext());
        root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(28), dp(24), dp(28), dp(28));
        root.setBackgroundResource(R.drawable.source_panel);

        LinearLayout header = new LinearLayout(requireContext());
        header.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(34)));
        header.addView(text(live() ? "直播线路" : "线路", 22, color(R.color.tv_theme_text)));
        count = text("", 12, color(R.color.tv_theme_text_secondary));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1);
        cp.leftMargin = dp(10);
        header.addView(count, cp);
        refresh = headerButton(header, "⟳ 刷新订阅", 104);
        refresh.setOnClickListener(v -> refreshSubscription());
        remove = headerButton(header, "移除订阅", 84);
        remove.setOnClickListener(v -> removeSubscription());
        add = headerButton(header, "＋ 添加", 76);
        add.setOnClickListener(v -> {
            FragmentActivity host = requireActivity();
            dismiss();
            // A live address is typed in the configuration dialog; the screen behind it loads it.
            if (live()) ConfigDialog.create().live().show(host);
            else SourceConfigDialog.showOn(host);
        });
        // Only a screen that takes an address (Settings, the live screen) can add a live one.
        if (live() && !(requireActivity() instanceof ConfigListener)) add.setVisibility(View.GONE);
        close = headerButton(header, "×", 32);
        close.setTextSize(24);
        close.setContentDescription("关闭");
        close.setOnClickListener(v -> dismiss());

        LinearLayout body = new LinearLayout(requireContext());
        body.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = dp(16);
        root.addView(body, bp);
        storeScroll = scroll();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 34);
        lp.rightMargin = dp(16);
        body.addView(storeScroll, lp);
        stores = column(storeScroll);
        lineScroll = scroll();
        body.addView(lineScroll, new LinearLayout.LayoutParams(0, -2, 66));
        lines = column(lineScroll);

        status = text("", 12, color(R.color.tv_theme_text_secondary));
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(10);
        root.addView(status, sp);
        dialog.setContentView(root);

        String subscription = args == null ? null : args.getString("subscription");
        pendingMessage = args == null ? null : args.getString("message");
        book = CatalogStore.read(type);
        selected = initialSelection(subscription);
        render();
        if (!TextUtils.isEmpty(pendingMessage)) message(pendingMessage);
        return dialog;
    }

    private TextView headerButton(LinearLayout header, String title, int width) {
        TextView view = button(title, 14);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(width), dp(32));
        params.leftMargin = dp(10);
        header.addView(view, params);
        return view;
    }

    private ScrollView scroll() {
        ScrollView view = new ScrollView(requireContext());
        view.setFillViewport(false);
        view.setClipToPadding(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        return view;
    }

    private LinearLayout column(ScrollView scroll) {
        LinearLayout column = new LinearLayout(requireContext());
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column);
        return column;
    }

    private boolean twoColumns() {
        return book != null && !book.isEmpty();
    }

    /** The store holding the line in use; else the catalog asked for; else the hand-added lines. */
    private String initialSelection(String subscription) {
        String current = currentUrl();
        for (CatalogBook.Subscription item : book.subscriptions()) {
            for (CatalogBook.Store store : item.stores) {
                if (store.lines == null) continue;
                for (CatalogBook.Line line : store.lines) if (line.url.equals(current)) return key(item, store);
            }
        }
        CatalogBook.Subscription asked = subscription == null ? null : book.find(subscription);
        if (asked != null && !asked.stores.isEmpty()) {
            CatalogBook.Candidate candidate = book.candidate(subscription);
            CatalogBook.Store store = candidate != null && candidate.store() != null ? candidate.store() : asked.stores.get(0);
            return key(asked, store);
        }
        return MANUAL;
    }

    private static String key(CatalogBook.Subscription subscription, CatalogBook.Store store) {
        return subscription.url + "\n" + store.url;
    }

    private CatalogBook.Subscription selectedSubscription() {
        if (MANUAL.equals(selected)) return null;
        return book.find(selected.substring(0, selected.indexOf('\n')));
    }

    private CatalogBook.Store selectedStore() {
        CatalogBook.Subscription subscription = selectedSubscription();
        return subscription == null ? null : subscription.store(selected.substring(selected.indexOf('\n') + 1));
    }

    /** Everything; a store picked on the left only redraws the right (renderLines), so focus stays put. */
    private void render() {
        if (lines == null) return;
        View focus = root.findFocus();
        Object focusTag = focus == null ? null : focus.getTag();
        int storeOffset = storeScroll.getScrollY();
        boolean two = twoColumns();
        if (!two || !MANUAL.equals(selected) && selectedStore() == null) selected = MANUAL;
        storeScroll.setVisibility(two ? View.VISIBLE : View.GONE);
        refresh.setVisibility(two ? View.VISIBLE : View.GONE);
        remove.setVisibility(two ? View.VISIBLE : View.GONE);
        if (getDialog() != null && getDialog().getWindow() != null)
            getDialog().getWindow().setLayout((int) (ResUtil.getScreenWidth() * (two ? .72f : .54f)), -2);
        if (two) renderStores();
        renderLines(focusTag);
        storeScroll.post(() -> storeScroll.scrollTo(0, storeOffset));
    }

    private void renderLines(Object focusTag) {
        int lineOffset = lineScroll.getScrollY();
        boolean two = twoColumns();
        boolean catalogSelected = selectedSubscription() != null;
        refresh.setEnabled(!busy && catalogSelected);
        remove.setEnabled(!busy && catalogSelected);
        refresh.setAlpha(catalogSelected ? 1 : .28f);
        remove.setAlpha(catalogSelected ? 1 : .28f);
        for (int i = 0; i < stores.getChildCount(); i++) {
            View child = stores.getChildAt(i);
            if (child.getTag() instanceof String tag && tag.startsWith("store:")) {
                child.setSelected(tag.equals("store:" + selected));
                child.setEnabled(!busy);
            }
        }
        int shown = MANUAL.equals(selected) ? renderManual() : renderStore();
        lineScroll.getLayoutParams().height = two ? dp(340) : dp(Math.min(264, Math.max(60, shown * 68 - 8)));
        storeScroll.getLayoutParams().height = dp(340);
        lineScroll.requestLayout();
        storeScroll.requestLayout();
        restoreFocus(focusTag);
        lineScroll.post(() -> lineScroll.scrollTo(0, lineOffset));
    }

    private void restoreFocus(Object tag) {
        if (tag == null) return;
        View view = root.findViewWithTag(tag);
        if (view != null && view.isEnabled() && view.isFocusable()) view.requestFocus();
    }

    private void focusStart() {
        if (lines == null) return;
        View current = lines.findViewWithTag("line:" + currentUrl());
        if (current != null && current.isEnabled()) {
            current.requestFocus();
            return;
        }
        View store = stores.findViewWithTag("store:" + selected);
        if (twoColumns() && store != null) store.requestFocus();
        else if (lines.getChildCount() > 0) lines.getChildAt(0).requestFocus();
    }

    private void renderStores() {
        stores.removeAllViews();
        storeRow(MANUAL, "手动添加", manualConfigs().size() + "");
        for (CatalogBook.Subscription subscription : book.subscriptions()) {
            boolean own = subscription.stores.size() == 1 && subscription.stores.get(0).url.equals(subscription.url);
            if (!own) {
                TextView title = text(subscription.name, 12, color(R.color.tv_theme_text_secondary));
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                title.setPadding(dp(12), dp(14), dp(12), dp(4));
                stores.addView(title, new LinearLayout.LayoutParams(-1, -2));
            }
            for (CatalogBook.Store store : subscription.stores) {
                int inner = children(subscription, store);
                String size = inner > 0 ? inner + " 仓" : store.lines == null ? "" : store.lines.size() + "";
                storeRow(key(subscription, store), own ? subscription.name : store.name, size, subscription.depth(store));
            }
            if (subscription.stores.isEmpty()) {
                TextView empty = text("目录里没有仓库", 13, color(R.color.tv_theme_text_secondary));
                empty.setPadding(dp(12), dp(6), dp(12), dp(6));
                stores.addView(empty);
            }
        }
    }

    /** The stores opened inside this one (a store that answered stores). */
    private static int children(CatalogBook.Subscription subscription, CatalogBook.Store store) {
        int count = 0;
        for (CatalogBook.Store other : subscription.stores) if (store.url.equals(other.parent)) count++;
        return count;
    }

    private void storeRow(String key, String name, String size) {
        storeRow(key, name, size, 0);
    }

    /** @param depth 0 for a store the catalog lists; a store found inside another is set in under it */
    private void storeRow(String key, String name, String size, int depth) {
        LinearLayout row = new LinearLayout(requireContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12 + 16 * depth), 0, dp(12), 0);
        row.setBackgroundResource(R.drawable.source_sidebar_selector);
        row.setFocusable(true);
        row.setFocusableInTouchMode(false);
        row.setTag("store:" + key);
        row.setId(View.generateViewId());
        row.setSelected(key.equals(selected));
        row.setEnabled(!busy);
        row.setContentDescription((depth > 0 ? "仓库里的仓库 " : "仓库 ") + name);
        TextView label = text(depth > 0 ? "└ " + name : name, 15, color(R.color.tv_theme_text));
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        if (!size.isEmpty()) row.addView(text(size, 12, color(R.color.tv_theme_text_secondary)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(48));
        params.topMargin = stores.getChildCount() == 0 ? 0 : dp(4);
        stores.addView(row, params);
        row.setOnFocusChangeListener((v, focused) -> {
            if (!focused || key.equals(selected)) return;
            if (pendingShow != null) handler.removeCallbacks(pendingShow);
            pendingShow = () -> select(key);
            handler.postDelayed(pendingShow, SHOW_DELAY_MS);
        });
        row.setOnClickListener(v -> {
            if (pendingShow != null) handler.removeCallbacks(pendingShow);
            if (!key.equals(selected)) select(key);
            View target = firstFocusable(lines);
            // A store of stores has no lines: OK goes down to the first store inside it.
            if (target == null) target = firstInner();
            if (target != null) target.requestFocus();
        });
    }

    private View firstInner() {
        CatalogBook.Subscription subscription = selectedSubscription();
        CatalogBook.Store store = selectedStore();
        if (subscription == null || store == null) return null;
        for (CatalogBook.Store other : subscription.stores)
            if (store.url.equals(other.parent)) return stores.findViewWithTag("store:" + key(subscription, other));
        return null;
    }

    private static View firstFocusable(View view) {
        if (view.isFocusable() && view.isEnabled()) return view;
        if (view instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = firstFocusable(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private void select(String key) {
        if (!isAdded() || busy) return;
        selected = key;
        lineScroll.scrollTo(0, 0);
        View focus = root.findFocus();
        renderLines(focus == null ? null : focus.getTag());
    }

    /** The hand-added lines: every configuration that is no catalog's own address and no catalog lists. */
    private List<Config> manualConfigs() {
        Set<String> hidden = new HashSet<>();
        if (book != null) {
            hidden.addAll(book.catalogsOnly());
            hidden.addAll(book.listedLines());
        }
        List<Config> result = new ArrayList<>();
        for (Config item : Config.getAll(type)) if (!hidden.contains(item.getUrl())) result.add(item);
        return result;
    }

    private int renderManual() {
        lines.removeAllViews();
        List<Config> items = manualConfigs();
        count.setText(twoColumns() ? "" : items.size() + " 条");
        if (items.isEmpty()) {
            TextView empty = button(twoColumns() ? "没有手动添加的线路，点击添加" : "还没有线路，点击添加", 15);
            empty.setTag("empty");
            lines.addView(empty, new LinearLayout.LayoutParams(-1, dp(60)));
            empty.setOnClickListener(v -> add.performClick());
            return 1;
        }
        for (Config item : items) {
            LinearLayout row = lineRow(item.getUrl(), item.getDesc(), null);
            ImageView delete = new ImageView(requireContext());
            boolean current = item.getUrl().equals(currentUrl());
            delete.setImageResource(R.drawable.ic_source_trash);
            delete.setColorFilter(color(R.color.tv_theme_text));
            delete.setPadding(dp(10), dp(10), dp(10), dp(10));
            delete.setBackgroundResource(R.drawable.source_field);
            delete.setFocusable(true);
            delete.setFocusableInTouchMode(false);
            delete.setTag("delete:" + item.getId());
            LinearLayout.LayoutParams del = new LinearLayout.LayoutParams(dp(40), dp(40));
            del.leftMargin = dp(10);
            row.addView(delete, del);
            delete.setEnabled(!busy && !current);
            delete.setAlpha(current ? .28f : 1);
            delete.setContentDescription(current ? "当前线路，请先切换再删除" : "删除线路 " + item.getDesc());
            delete.setOnClickListener(v -> new MaterialAlertDialogBuilder(requireContext()).setTitle("删除「" + item.getDesc() + "」？").setMessage(live() ? "只删除这条直播线路；其他线路不受影响。" : "会同时删除此线路的播放历史和收藏；其他线路不受影响。")
                    .setNegativeButton("取消", null).setPositiveButton("删除", (d, w) -> {
                        item.delete();
                        render();
                        message("已删除线路");
                        add.requestFocus();
                    }).show());
            row.findViewWithTag("line:" + item.getUrl()).setOnClickListener(v -> activate(item, null, null));
        }
        return items.size();
    }

    private int renderStore() {
        lines.removeAllViews();
        CatalogBook.Subscription subscription = selectedSubscription();
        CatalogBook.Store store = selectedStore();
        if (subscription == null || store == null) return 0;
        count.setText("");
        if (!store.isRead()) {
            readStore(subscription.url, store.url);
            TextView wait = text("正在读取「" + store.name + "」的线路…", 14, color(R.color.tv_theme_text_secondary));
            wait.setPadding(dp(14), dp(18), dp(14), dp(18));
            lines.addView(wait);
            return 1;
        }
        int inner = children(subscription, store);
        if (inner > 0) {
            TextView note = text("「" + store.name + "」里是 " + inner + " 个仓库，已列在左侧，选一个看它的线路", 14, color(R.color.tv_theme_text_secondary));
            note.setPadding(dp(14), dp(18), dp(14), dp(18));
            lines.addView(note);
            return 1;
        }
        int shown = 0;
        for (CatalogBook.Line line : store.lines) {
            boolean last = line.url.equals(subscription.lastLine) && !line.url.equals(currentUrl());
            LinearLayout row = lineRow(line.url, line.name, last ? "上次成功" : null);
            row.findViewWithTag("line:" + line.url).setOnClickListener(v -> activate(Config.find(line.url, line.name, type), subscription.url, store.url));
            shown++;
        }
        if (store.error != null) {
            TextView retry = button((store.lines.isEmpty() ? "读取失败：" : "上次读取失败：") + store.error + "　按确认重试", 13);
            retry.setTag("retry");
            retry.setSingleLine(true);
            retry.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(52));
            params.topMargin = lines.getChildCount() == 0 ? 0 : dp(8);
            lines.addView(retry, params);
            retry.setEnabled(!busy);
            retry.setOnClickListener(v -> {
                CatalogStore.edit(type, book -> {
                    CatalogBook.Subscription item = book.find(subscription.url);
                    CatalogBook.Store target = item == null ? null : item.store(store.url);
                    if (target != null && !target.url.equals(item.url)) {
                        target.lines = null;
                        target.error = null;
                    }
                    return null;
                });
                if (store.url.equals(subscription.url)) refreshSubscription();
            });
            shown++;
        } else if (store.lines.isEmpty()) {
            TextView empty = text("这个仓库没有线路", 14, color(R.color.tv_theme_text_secondary));
            empty.setPadding(dp(14), dp(18), dp(14), dp(18));
            lines.addView(empty);
            shown++;
        }
        return Math.max(shown, 1);
    }

    /** One line: its name, 使用中 or another note; the clickable part is tagged "line:" + address. */
    private LinearLayout lineRow(String url, String name, String note) {
        boolean current = url.equals(currentUrl());
        LinearLayout row = new LinearLayout(requireContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, dp(60));
        rp.topMargin = lines.getChildCount() == 0 ? 0 : dp(8);
        lines.addView(row, rp);
        LinearLayout select = new LinearLayout(requireContext());
        select.setGravity(Gravity.CENTER_VERTICAL);
        select.setPadding(dp(14), 0, dp(14), 0);
        select.setBackgroundResource(R.drawable.source_line_row);
        select.setSelected(current);
        select.setFocusable(true);
        select.setFocusableInTouchMode(false);
        select.setEnabled(!busy);
        select.setTag("line:" + url);
        select.setContentDescription("切换线路 " + name);
        View left = stores.findViewWithTag("store:" + selected);
        if (twoColumns() && left != null) select.setNextFocusLeftId(left.getId());
        row.addView(select, new LinearLayout.LayoutParams(0, -1, 1));
        ImageView icon = new ImageView(requireContext());
        icon.setImageResource(R.drawable.ic_home_lines);
        icon.setColorFilter(current ? color(R.color.tv_theme_primary) : color(R.color.tv_theme_text_secondary));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        select.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView label = text(name, 15, color(R.color.tv_theme_text));
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.leftMargin = dp(12);
        select.addView(label, lp);
        String badge = current ? "使用中" : note;
        if (badge != null) {
            TextView view = text(badge, 11, current ? color(R.color.tv_theme_primary) : color(R.color.tv_theme_text_secondary));
            view.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(color(R.color.tv_theme_selected));
            bg.setCornerRadius(dp(5));
            view.setBackground(bg);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(current ? 48 : 60), dp(24));
            params.leftMargin = dp(10);
            select.addView(view, params);
        }
        return row;
    }

    private void readStore(String subscription, String store) {
        if (!reading.add(store)) return;
        Task.execute(() -> {
            CatalogFetch.readStore(type, subscription, store, CatalogFetch.TAG);
            handler.post(() -> reading.remove(store));
        });
    }

    private void refreshSubscription() {
        CatalogBook.Subscription subscription = selectedSubscription();
        if (subscription == null || busy) return;
        String url = subscription.url;
        String name = subscription.name;
        controls(true);
        message("正在刷新「" + name + "」…");
        Task.execute(() -> {
            String result;
            try {
                Catalog.Listing listing = CatalogFetch.read(url, CatalogFetch.TAG, type);
                if (!listing.isCatalog()) {
                    result = "「" + name + "」现在不是目录了，已保留原来的目录";
                } else {
                    CatalogStore.edit(type, book -> {
                        book.register(url, name, listing, System.currentTimeMillis());
                        book.forget(url);
                        return null;
                    });
                    result = "已刷新「" + name + "」：" + (listing.stores().isEmpty() ? listing.lines().size() + " 条线路" : listing.stores().size() + " 个仓库");
                }
            } catch (Exception e) {
                result = "刷新失败，已保留原来的目录：" + CatalogFetch.message(e);
            }
            String text = result;
            handler.post(() -> {
                if (!isAdded()) return;
                controls(false);
                book = CatalogStore.read(type);
                render();
                message(text);
            });
        });
    }

    private void removeSubscription() {
        CatalogBook.Subscription subscription = selectedSubscription();
        if (subscription == null || busy) return;
        new MaterialAlertDialogBuilder(requireContext()).setTitle("移除订阅「" + subscription.name + "」？")
                .setMessage(live() ? "只移除这个订阅的目录。用过的直播线路会留在「手动添加」里。" : "只移除这个订阅的目录。用过的线路连同它们的播放历史和收藏会留在「手动添加」里。")
                .setNegativeButton("取消", null).setPositiveButton("移除", (d, w) -> {
                    String url = subscription.url;
                    CatalogStore.edit(type, book -> book.remove(url));
                    // The catalog's own address was never a line of its own: it goes with the catalog. So do its
                    // lines that were tried and never worked (no time: never loaded, so no history either).
                    if (!subscription.sites && !url.equals(currentUrl())) Config.delete(url, type);
                    Set<String> listed = new HashSet<>();
                    for (CatalogBook.Store store : subscription.stores) if (store.lines != null) for (CatalogBook.Line line : store.lines) listed.add(line.url);
                    Set<String> others = CatalogStore.read(type).listedLines();
                    for (Config item : Config.getAll(type))
                        if (listed.contains(item.getUrl()) && !others.contains(item.getUrl()) && item.getTime() == 0 && !item.getUrl().equals(currentUrl())) Config.delete(item.getUrl(), type);
                    book = CatalogStore.read(type);
                    selected = MANUAL;
                    render();
                    message("已移除订阅「" + subscription.name + "」");
                    focusStart();
                }).show();
    }

    private void message(String text) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    private void controls(boolean value) {
        busy = value;
        switching = false;
        setCancelable(!value);
        add.setEnabled(!value);
        close.setEnabled(!value);
    }

    private void activate(Config item, String subscription, String store) {
        if (busy || !live() && SourceManager.busy()) return;
        if (item.getUrl().equals(currentUrl())) {
            message("正在使用「" + item.getDesc() + "」");
            return;
        }
        String name = item.getDesc();
        controls(true);
        render();
        message("正在切换到「" + name + "」…");
        Callback callback = new Callback() {
            @Override
            public void success() {
                if (subscription != null) CatalogStore.edit(type, book -> {
                    book.remember(subscription, store, item.getUrl());
                    return null;
                });
                if (!isAdded()) return;
                controls(false);
                book = CatalogStore.read(type);
                render();
                message("已切换至「" + (live() ? LiveConfig.getDesc() : VodConfig.getDesc()) + "」");
                View row = lines.findViewWithTag("line:" + item.getUrl());
                if (row != null) row.requestFocus();
            }

            @Override
            public void error(String message) {
                if (!isAdded()) return;
                controls(false);
                book = CatalogStore.read(type);
                render();
                message("「" + name + "」：" + message);
                // Focus stays on the line that failed: the next one is a key away.
                View row = lines.findViewWithTag("line:" + item.getUrl());
                if (row != null) row.requestFocus();
            }
        };
        switching = !live();
        if (live()) activateLive(item, callback);
        else SourceManager.activate(item, callback);
    }

    /**
     * A live address is loaded in place of the one in use; when it fails the one before is loaded again (as the live
     * screen does for an address typed in), so the channels never stay empty. The live screen redraws on success.
     */
    private static void activateLive(Config item, Callback callback) {
        Config previous = LiveConfig.get().getConfig();
        LiveConfig.load(item, new Callback() {
            @Override
            public void success() {
                RefreshEvent.live();
                callback.success();
            }

            @Override
            public void error(String message) {
                if (previous != null && !previous.isEmpty() && !previous.getUrl().equals(item.getUrl())) LiveConfig.load(previous, new Callback());
                callback.error(message);
            }
        });
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void loaded(ConfigEvent event) {
        if (event.type() == ConfigEvent.Type.COMMON) replaced();
    }

    /** Another load (a cast, a phone) in the place of the one asked for here: that one no longer answers. */
    private void replaced() {
        if (!switching || SourceManager.busy()) return;
        controls(false);
        book = CatalogStore.read(type);
        render();
        message("切换没有完成，已改为加载其他配置");
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void saved(SourceManager.Saved event) {
        if (!busy) render();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void changed(CatalogStore.Changed event) {
        if (busy || lines == null || event.type() != type) return;
        book = CatalogStore.read(type);
        render();
    }

    @Override
    public void onStart() {
        super.onStart();
        getDialog().getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        getDialog().getWindow().setDimAmount(0.72f);
        getDialog().getWindow().setLayout((int) (ResUtil.getScreenWidth() * (twoColumns() ? .72f : .54f)), -2);
        EventBus.getDefault().register(this);
        replaced();
        // Asked once the window is attached (earlier, nothing took it and the first press only found a focus).
        if (!started) root.post(this::focusStart);
        started = true;
    }

    @Override
    public void onStop() {
        EventBus.getDefault().unregister(this);
        handler.removeCallbacksAndMessages(null);
        super.onStop();
    }
}
