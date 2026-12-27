package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;
import android.os.Bundle;
import android.view.View;

import androidx.activity.ComponentDialog;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.OneShotPreDrawListener;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.databinding.DialogSiteBinding;
import com.fongmi.android.tv.impl.SiteListener;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.activity.VodActivity;
import com.fongmi.android.tv.ui.adapter.SiteAdapter;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.utils.Notify;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class SiteDialog extends BaseAlertDialog implements SiteAdapter.OnClickListener {

    private static final int GRID_COUNT = 10;

    // Back in front of the two choices goes to the list; with the list in front it closes the dialog as always.
    private final OnBackPressedCallback back = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            hideChoices();
        }
    };

    private RecyclerView.ItemDecoration decoration;
    private DialogSiteBinding binding;
    private SiteListener listener;
    private SiteAdapter adapter;
    private boolean restored;
    private boolean choose;
    private boolean action;
    private Site picked;
    private int type;

    public static SiteDialog create() {
        return new SiteDialog();
    }

    public SiteDialog search() {
        type = 1;
        return this;
    }

    public SiteDialog action() {
        action = true;
        return this;
    }

    /** Home's list: the source picked is opened, or made the home source, which on the TV only names Home (issue #103). */
    public SiteDialog choose() {
        choose = true;
        return this;
    }

    public void show(FragmentActivity activity) {
        show(activity.getSupportFragmentManager(), null);
        if (activity instanceof SiteListener) listener = (SiteListener) activity;
    }

    private boolean list() {
        return Setting.getSiteMode() == 0 || adapter.getItemCount() < GRID_COUNT;
    }

    private int getCount() {
        return list() ? 1 : Math.clamp((int) Math.ceil((double) adapter.getItemCount() / GRID_COUNT), 2, 3);
    }

    private int getIcon() {
        return list() ? com.fongmi.android.tv.R.drawable.ic_site_grid : com.fongmi.android.tv.R.drawable.ic_site_list;
    }

    private float getWidth() {
        return 0.4f + (getCount() - 1) * 0.2f;
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = DialogSiteBinding.inflate(getLayoutInflater());
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        return builder().setView(getBinding().getRoot());
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Dialog dialog = super.onCreateDialog(savedInstanceState);
        restored = savedInstanceState != null;
        if (dialog instanceof ComponentDialog component) component.getOnBackPressedDispatcher().addCallback(back);
        return dialog;
    }

    @Override
    protected void initView() {
        adapter = new SiteAdapter(this);
        if (action) binding.action.setVisibility(View.VISIBLE);
        setType(type);
        setRecyclerView();
        setMode();
    }

    @Override
    protected void initEvent() {
        binding.mode.setOnClickListener(this::onMode);
        binding.select.setOnClickListener(v -> adapter.selectAll());
        binding.cancel.setOnClickListener(v -> adapter.cancelAll());
        binding.search.setOnClickListener(v -> setType(v.isSelected() ? 0 : 1));
        binding.change.setOnClickListener(v -> setType(v.isSelected() ? 0 : 2));
        binding.open.setOnClickListener(v -> open(picked));
        binding.home.setOnClickListener(v -> setHome(picked));
    }

    private void setRecyclerView() {
        binding.recycler.setAdapter(adapter);
        binding.recycler.setHasFixedSize(true);
        binding.recycler.setItemAnimator(null);
        if (decoration != null) binding.recycler.removeItemDecoration(decoration);
        binding.recycler.addItemDecoration(decoration = new SpaceItemDecoration(getCount(), 16));
        binding.recycler.setLayoutManager(new GridLayoutManager(requireContext(), getCount()));
        if (!binding.mode.hasFocus()) focus(adapter.indexOf(VodConfig.get().getHome()));
    }

    /** Scrolls to a source and puts the remote on it with the layout that shows it: a long list takes longer than any fixed wait. */
    private void focus(int position) {
        binding.recycler.getLayoutManager().scrollToPosition(position);
        OneShotPreDrawListener.add(binding.recycler, () -> {
            RecyclerView.ViewHolder holder = binding.recycler.findViewHolderForAdapterPosition(position);
            if (holder != null) holder.itemView.requestFocus();
        });
    }

    private void showChoices(Site item) {
        picked = item;
        binding.source.setText(item.getName());
        binding.choices.setVisibility(View.VISIBLE);
        binding.open.requestFocus();
        // Keeps its place, so the dialog stays as large as it was.
        binding.recycler.setVisibility(View.INVISIBLE);
        back.setEnabled(true);
    }

    private void hideChoices() {
        back.setEnabled(false);
        binding.recycler.setVisibility(View.VISIBLE);
        binding.choices.setVisibility(View.GONE);
        focus(adapter.indexOf(picked));
    }

    private void setType(int type) {
        binding.search.setSelected(type == 1);
        binding.change.setSelected(type == 2);
        binding.select.setClickable(type > 0);
        binding.cancel.setClickable(type > 0);
        adapter.setType(this.type = type);
    }

    private void setMode() {
        if (adapter.getItemCount() < GRID_COUNT) Setting.putSiteMode(0);
        binding.mode.setEnabled(adapter.getItemCount() >= GRID_COUNT);
        binding.mode.setImageResource(getIcon());
    }

    private void setWidth() {
        setWidth(getWidth());
    }

    private void onMode(View view) {
        Setting.putSiteMode(Math.abs(Setting.getSiteMode() - 1));
        setRecyclerView();
        setMode();
        setWidth();
    }

    @Override
    public void onItemClick(Site item) {
        if (choose) showChoices(item);
        else setHome(item);
    }

    private void open(Site item) {
        if (isCurrent(item)) VodActivity.start(requireActivity(), item.getKey());
        dismiss();
    }

    private void setHome(Site item) {
        if (listener != null && isCurrent(item)) listener.setSite(item);
        dismiss();
    }

    /** Not when a phone, say, has put another configuration in place since the list was opened. */
    private boolean isCurrent(Site item) {
        boolean current = SiteAdapter.isCurrent(VodConfig.get().getSites(), item);
        if (!current) Notify.show(com.fongmi.android.tv.R.string.source_changed);
        return current;
    }

    @Override
    public void onStart() {
        super.onStart();
        // One that Android brings back knows neither what it was opened for nor who asked: OK in it did nothing.
        if (restored || adapter.getItemCount() == 0) dismiss();
        else setWidth();
    }
}
