package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.OneShotPreDrawListener;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.DanmakuApi;
import com.fongmi.android.tv.api.DanmakuName;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.databinding.DialogDanmakuPickBinding;
import com.fongmi.android.tv.playback.vod.DanmakuSession;
import com.fongmi.android.tv.player.media.PlaySpec;
import com.fongmi.android.tv.ui.activity.VideoActivity;
import com.fongmi.android.tv.ui.adapter.DanmakuAdapter;
import com.fongmi.android.tv.ui.adapter.DanmakuPickAdapter;
import com.fongmi.android.tv.ui.adapter.DanmakuPickAdapter.Row;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 更多 → 换弹幕 (#103): every danmaku there is for the playing episode, beside the picture. Picking one shows it at
 * once and the window stays, so that the next can be tried; Back closes it. All it shows comes from the player's own
 * screen, which draws it anew whenever something changed there.
 */
public final class DanmakuPickDialog extends BaseSideSheetDialog implements DanmakuPickAdapter.Listener {

    private static final String TAG = DanmakuPickDialog.class.getSimpleName();
    private static final String AUTO = "auto", WORD = "word";

    private DialogDanmakuPickBinding binding;
    private DanmakuPickAdapter adapter;
    // The row the remote was on last.
    private int focused;

    public static void show(FragmentActivity activity) {
        if (activity.getSupportFragmentManager().findFragmentByTag(TAG) == null) new DanmakuPickDialog().show(activity.getSupportFragmentManager(), TAG);
    }

    private VideoActivity screen() {
        return (VideoActivity) requireActivity();
    }

    @Override
    protected int getWidth() {
        return Math.min(ResUtil.dp2px(460), ResUtil.getScreenWidth() / 2);
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle savedInstanceState) {
        Dialog dialog = super.onCreateDialog(savedInstanceState);
        // The picture keeps its brightness: the danmaku running beside the window shows whether the choice fits.
        if (dialog.getWindow() != null) dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        return dialog;
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return binding = DialogDanmakuPickBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        binding.recycler.setItemAnimator(null);
        binding.recycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.recycler.setAdapter(adapter = new DanmakuPickAdapter(this));
        screen().getDanmaku().open(this::render);
    }

    /** On the row in use, with rows above it in sight: at the very top it hid 自动选择 and 改搜索词 (LDPlayer, 2026-12-26). */
    private void open(int position) {
        focus(position);
        ((LinearLayoutManager) binding.recycler.getLayoutManager()).scrollToPositionWithOffset(position, ResUtil.dp2px(220));
    }

    /** Scrolls to a row and puts the remote on it with the layout that shows it. */
    private void focus(int position) {
        binding.recycler.scrollToPosition(position);
        OneShotPreDrawListener.add(binding.recycler, () -> {
            RecyclerView.ViewHolder holder = binding == null ? null : binding.recycler.findViewHolderForAdapterPosition(position);
            if (holder != null) holder.itemView.requestFocus();
        });
    }

    private void render() {
        if (binding == null) return;
        binding.status.setText(getStatus());
        View row = binding.recycler.getFocusedChild();
        int position = row == null ? RecyclerView.NO_POSITION : binding.recycler.getChildAdapterPosition(row);
        if (position != RecyclerView.NO_POSITION) focused = position;
        boolean first = adapter.getItemCount() == 0;
        if (!adapter.setRows(getRows()) || adapter.getItemCount() == 0) return;
        // Also when the rows come after the window, opened before the first address: no key leads from the empty list into them.
        if (first) open(adapter.getStart());
        else OneShotPreDrawListener.add(binding.recycler, this::keepFocus);
    }

    /** The row the remote was on is gone (other words, a shorter list), whatever has the focus now: it goes to the one nearest to where that was. */
    private void keepFocus() {
        if (binding != null && binding.recycler.getFocusedChild() == null && !binding.recycler.isInTouchMode() && adapter.getItemCount() > 0) focus(adapter.getNearest(focused));
    }

    private String getStatus() {
        DanmakuSession danmaku = screen().getDanmaku();
        PlaySpec spec = danmaku.getSpec();
        if (screen().isDanmakuAwaited()) return getString(R.string.danmaku_pick_waiting);
        if (!screen().isDanmakuOn()) return getString(R.string.danmaku_pick_off);
        if (spec == null || spec.getSelectedDanmaku() == null) return getString(danmaku.isSearching() ? R.string.danmaku_searching : R.string.danmaku_pick_nothing);
        int count = screen().getDanmakuCount();
        if (count == VideoActivity.DANMAKU_LOADING) return getString(R.string.danmaku_loading);
        if (count == VideoActivity.DANMAKU_FAILED) return getString(R.string.danmaku_pick_failed);
        return count == 0 ? getString(R.string.danmaku_pick_empty) : getString(R.string.danmaku_pick_loaded, count);
    }

    private List<Row> getRows() {
        List<Row> rows = new ArrayList<>();
        DanmakuSession danmaku = screen().getDanmaku();
        PlaySpec spec = danmaku.getSpec();
        if (spec == null) return rows;
        rows.add(Row.action(AUTO, getString(R.string.danmaku_pick_auto), getString(!danmaku.isByHand() && danmaku.isFollowing() ? R.string.danmaku_pick_auto_follow : R.string.danmaku_pick_auto_hint), screen().isDanmakuOn() && !danmaku.isByHand()));
        add(rows, R.string.danmaku_pick_own, spec.getDanmakus(Danmaku.SOURCE));
        add(rows, R.string.danmaku_pick_plugin, spec.getDanmakus(Danmaku.PUSH));
        rows.add(Row.text("search", getString(R.string.danmaku_pick_search)));
        if (!DanmakuApi.hasApi()) {
            rows.add(Row.text("state", getString(R.string.danmaku_pick_no_api)));
            return rows;
        }
        String word = danmaku.getWord();
        rows.add(Row.action(WORD, getString(R.string.danmaku_pick_word), word.isEmpty() ? "" : getString(R.string.danmaku_pick_word_now, word), false));
        // Found with other words than these: the one in force is always there to be seen.
        Danmaku shown = spec.getSelectedDanmaku();
        if (shown != null && Danmaku.API.equals(shown.getOrigin()) && !danmaku.getResults().contains(shown)) add(rows, 0, List.of(shown));
        if (danmaku.isSearching()) rows.add(Row.text("state", getString(R.string.danmaku_searching)));
        else if (word.isEmpty()) rows.add(Row.text("state", getString(R.string.danmaku_pick_no_name)));
        else if (danmaku.isFailed()) rows.add(Row.text("state", getString(R.string.danmaku_pick_search_failed)));
        else if (danmaku.getResults().isEmpty()) rows.add(Row.text("state", getString(R.string.danmaku_pick_none)));
        else add(rows, 0, danmaku.getResults());
        return rows;
    }

    private void add(List<Row> rows, int title, List<Danmaku> items) {
        if (items.isEmpty()) return;
        if (title != 0) rows.add(Row.text("title" + title, getString(title)));
        Danmaku shown = screen().isDanmakuOn() ? screen().getDanmaku().getSpec().getSelectedDanmaku() : null;
        for (int i = 0; i < items.size(); i++) {
            Danmaku item = items.get(i);
            rows.add(new Row(title + ":" + i + ":" + item.getUrl(), DanmakuAdapter.getName(item, i), DanmakuName.of(item).platform(), item.equals(shown), false, item));
        }
    }

    @Override
    public void onRowClick(Row row) {
        if (row.item() != null) screen().pickDanmaku(row.item());
        else if (AUTO.equals(row.key())) screen().restoreDanmaku();
        else if (WORD.equals(row.key())) DanmakuWordDialog.show(this, screen().getDanmaku().getWord());
    }

    void onWord(String word) {
        screen().getDanmaku().search(word);
    }

    @Override
    public void onDestroyView() {
        screen().getDanmaku().close();
        binding = null;
        super.onDestroyView();
    }
}
