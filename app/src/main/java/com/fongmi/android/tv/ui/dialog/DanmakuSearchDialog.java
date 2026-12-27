package com.fongmi.android.tv.ui.dialog;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.media3.common.MediaMetadata;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.DanmakuApi;
import com.fongmi.android.tv.api.DanmakuMatch;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.databinding.DialogDanmakuSearchBinding;
import com.fongmi.android.tv.impl.DanmakuListener;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.media.PlaySpec;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.ui.adapter.DanmakuAdapter;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;

import java.util.List;

public final class DanmakuSearchDialog extends BaseBottomSheetDialog implements DanmakuAdapter.OnClickListener, DanmakuListener {

    private final DanmakuAdapter adapter;
    private DialogDanmakuSearchBinding binding;
    private PlayerManager player;
    // What played when the search began: the results are for this episode.
    private PlaySpec asked;
    // The words last searched with; null before the first search.
    private String sent;
    private Runnable stop = () -> {};

    public DanmakuSearchDialog() {
        this.adapter = new DanmakuAdapter(this);
    }

    public static DanmakuSearchDialog create() {
        return new DanmakuSearchDialog();
    }

    public DanmakuSearchDialog player(PlayerManager player) {
        this.player = player;
        return this;
    }

    public void show(FragmentActivity activity) {
        for (Fragment f : activity.getSupportFragmentManager().getFragments()) if (f instanceof DanmakuSearchDialog) return;
        show(activity.getSupportFragmentManager(), null);
    }

    /** Another address plays: when it is another episode's, the search is made again, with the words it was made with. What stands in the field since has not been sent by the user. */
    public static void playChanged(FragmentActivity activity) {
        for (Fragment f : activity.getSupportFragmentManager().getFragments()) if (f instanceof DanmakuSearchDialog dialog && dialog.binding != null && dialog.sent != null && !dialog.isCurrent()) dialog.search(dialog.sent);
    }

    private boolean isCurrent() {
        return asked != null && asked.isSameEpisode(player.getPlaySpec());
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return binding = DialogDanmakuSearchBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        binding.recycler.setAdapter(adapter);
        binding.recycler.setItemAnimator(null);
        binding.recycler.setHasFixedSize(false);
        binding.recycler.addItemDecoration(new SpaceItemDecoration(1, 16));
        Util.showKeyboard(binding.keyword);
        setKeyword(getTitle());
        if (getKeyword().isEmpty()) binding.emptyHint.setText(R.string.media_danmaku_name_required);
    }

    @Override
    protected void initEvent() {
        binding.setting.setOnClickListener(this::onSetting);
        binding.searchAction.setOnClickListener(view -> search());
        binding.keyword.setOnEditorActionListener((textView, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) search();
            return true;
        });
        binding.keyword.setOnKeyListener((view, keyCode, event) -> {
            if (KeyUtil.isActionDown(event) && KeyUtil.isDownKey(event) && binding.recycler.getVisibility() == VISIBLE) return binding.recycler.requestFocus();
            return false;
        });
    }

    @Override
    public void onItemClick(Danmaku item) {
        // Another episode may play by now: this one is not its.
        if (isCurrent()) {
            player.enableDanmaku(true);
            player.pickDanmaku(item.origin(Danmaku.API));
        }
        dismiss();
    }

    /** Nothing for a pushed link or a file, whose title is its address. */
    private CharSequence getTitle() {
        MediaMetadata metadata = player.getMetadata();
        return metadata == null || TextUtils.isEmpty(metadata.title) || DanmakuMatch.isAddress(metadata.title.toString()) ? "" : metadata.title;
    }

    private String getEpisode() {
        MediaMetadata metadata = player.getMetadata();
        return metadata == null || TextUtils.isEmpty(metadata.artist) ? "" : metadata.artist.toString().trim();
    }

    private void setKeyword(CharSequence text) {
        if (text == null) text = "";
        binding.keyword.setText(text);
        binding.keyword.setSelection(text.length());
    }

    private String getKeyword() {
        CharSequence text = binding.keyword.getText();
        return text == null ? "" : text.toString().trim();
    }

    private void onSetting(View view) {
        DanmakuApiDialog.show(this);
    }

    private void showProgress() {
        binding.emptyHint.setVisibility(GONE);
        binding.recycler.setVisibility(GONE);
        binding.progress.setVisibility(VISIBLE);
    }

    private void showResults(boolean empty) {
        if (binding == null) return;
        binding.emptyHint.setVisibility(empty ? VISIBLE : GONE);
        binding.emptyHint.setText(R.string.media_search_empty);
        binding.progress.setVisibility(GONE);
        binding.recycler.setVisibility(empty ? GONE : VISIBLE);
        // Not out of the field while other words are being typed.
        if (!empty && getKeyword().equals(sent)) binding.recycler.requestFocus();
    }

    /** By the user, with what stands in the field. */
    private void search() {
        if (search(getKeyword())) Util.hideKeyboard(binding.keyword);
    }

    /** False when nothing was sent. */
    private boolean search(String word) {
        stop.run();
        if (word.isEmpty() || DanmakuMatch.isAddress(word)) {
            adapter.clear();
            showResults(true);
            binding.emptyHint.setText(R.string.media_danmaku_name_required);
            return false;
        }
        if (DanmakuSetting.getEffectiveApiUrl().isEmpty()) {
            binding.emptyHint.setText(R.string.media_danmaku_api_required);
            binding.emptyHint.setVisibility(VISIBLE);
            DanmakuApiDialog.show(this);
            return false;
        }
        showProgress();
        adapter.clear();
        asked = player.getPlaySpec();
        sent = word;
        stop = DanmakuApi.search(word, getEpisode(), this::onSuccess, this::onError);
        return true;
    }

    @Override
    public void setDanmakuApi(String url) {
        DanmakuSetting.putApiUrl(url);
        if (!getKeyword().isEmpty() && !TextUtils.isEmpty(DanmakuSetting.getEffectiveApiUrl())) search();
    }

    private void onSuccess(List<Danmaku> items) {
        if (binding == null) return;
        adapter.addAll(items);
        showResults(items.isEmpty());
        if (items.isEmpty()) Notify.show(R.string.error_empty);
    }

    private void onError(Exception e) {
        if (binding == null) return;
        showResults(true);
        binding.emptyHint.setText(R.string.media_search_failed);
        Notify.show(TextUtils.isEmpty(e.getMessage()) ? ResUtil.getString(R.string.error_empty) : e.getMessage());
    }

    @Override
    public void onDestroyView() {
        binding = null;
        stop.run();
        super.onDestroyView();
    }
}
