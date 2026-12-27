package com.fongmi.android.tv.ui.dialog;

import android.os.Bundle;
import android.view.inputmethod.EditorInfo;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogUaBinding;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.utils.QRCode;
import com.fongmi.android.tv.utils.ResUtil;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

/** The words 换弹幕 searches with, typed on the TV or sent from a phone as the settings' texts are. */
public class DanmakuWordDialog extends BaseAlertDialog {

    private DialogUaBinding binding;

    static void show(DanmakuPickDialog parent, String word) {
        DanmakuWordDialog dialog = new DanmakuWordDialog();
        Bundle args = new Bundle();
        args.putString("word", word);
        dialog.setArguments(args);
        dialog.show(parent.getChildFragmentManager(), null);
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = DialogUaBinding.inflate(getLayoutInflater());
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        return builder().setView(getBinding().getRoot());
    }

    @Override
    protected void initView() {
        String word = requireArguments().getString("word", "");
        binding.text.setHint(R.string.danmaku_pick_word_hint);
        binding.text.setText(word);
        binding.text.setSelection(word.length());
        binding.code.setImageBitmap(QRCode.getBitmap(Server.get().getAddress(4), 200, 0));
        binding.info.setText(ResUtil.getString(R.string.push_info, Server.get().getAddress(4)).replace("，", "\n"));
    }

    @Override
    protected void initEvent() {
        binding.positive.setOnClickListener(view -> onPositive());
        binding.negative.setOnClickListener(view -> dismiss());
        binding.text.setOnEditorActionListener((textView, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) onPositive();
            return true;
        });
    }

    private void onPositive() {
        String word = binding.text.getText().toString().trim();
        if (!word.isEmpty() && getParentFragment() instanceof DanmakuPickDialog parent) parent.onWord(word);
        dismiss();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onServerEvent(ServerEvent event) {
        if (event.type() != ServerEvent.Type.SETTING) return;
        binding.text.setText(event.text());
        onPositive();
    }

    @Override
    public void onStart() {
        super.onStart();
        setWidth(0.55f);
        EventBus.getDefault().register(this);
    }

    @Override
    public void onStop() {
        super.onStop();
        EventBus.getDefault().unregister(this);
    }
}
