package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.databinding.ActivityKeepBinding;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.follow.FollowChecker;
import com.fongmi.android.tv.follow.KeepShelf;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.source.SourceManager;
import com.fongmi.android.tv.ui.adapter.KeepAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.utils.Notify;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.List;

public class KeepActivity extends BaseActivity implements KeepAdapter.OnClickListener {

    private ActivityKeepBinding mBinding;
    private KeepAdapter mAdapter;
    private final KeepShelf mShelf = new KeepShelf();
    private boolean switching;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, KeepActivity.class));
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityKeepBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        setRecyclerView();
        getKeep();
    }

    private void setRecyclerView() {
        mBinding.recycler.setHasFixedSize(true);
        mBinding.recycler.setItemAnimator(null);
        mBinding.recycler.setAdapter(mAdapter = new KeepAdapter(this));
        mBinding.recycler.setLayoutManager(new GridLayoutManager(this, Product.getColumn()));
        mBinding.recycler.addItemDecoration(new SpaceItemDecoration(Product.getColumn(), 16));
    }

    private void getKeep() {
        List<Keep> items = Keep.getVod();
        setHistory(items);
        mAdapter.setItems(mShelf.arrange(items, mAdapter::isNews), () -> {
            mBinding.progressLayout.showContent(true, mAdapter.getItemCount());
            if (mAdapter.getItemCount() == 0) mAdapter.setDelete(false);
            mAdapter.redrawUpdated();
        });
    }

    /** The favorites are those of every configuration, each with a history of its own. */
    private void setHistory(List<Keep> items) {
        mAdapter.setWatched(FollowChecker.watched(items.stream().map(Keep::getCid).distinct().flatMap(cid -> History.get(cid).stream()).toList()));
        mAdapter.setProgress(KeepShelf.progress(items, History.all(), History::isDrama));
    }

    private void loadConfig(Config config, Keep item) {
        // When its configuration does not load, the one in use stays.
        SourceManager.activate(config, new Callback() {
            @Override
            public void start() {
                switching = true;
                Notify.progress(getActivity());
            }

            @Override
            public void success() {
                hideProgress();
                VideoActivity.start(getActivity(), item.getSiteKey(), item.getVodId(), item.getVodName(), item.getVodPic());
            }

            @Override
            public void error(String msg) {
                hideProgress();
                Notify.show(msg);
            }
        });
    }

    private void hideProgress() {
        if (switching) Notify.dismiss();
        switching = false;
    }

    /** Another load (a cast, a phone) in the place of the one asked for here: that one no longer answers. */
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        if (event.type() == ConfigEvent.Type.COMMON && !SourceManager.busy()) hideProgress();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (event.getType() == RefreshEvent.Type.KEEP) getKeep();
        // The history tells where each was left and which season was watched last. The favorites are the same.
        if (event.getType() != RefreshEvent.Type.HISTORY) return;
        // Those that are kept, not those on the page: one kept a moment ago, or given another id, is only on its way there.
        setHistory(Keep.getVod());
        mAdapter.redrawUpdated();
    }

    @Override
    public void onItemClick(Keep item) {
        Config config = Config.find(item.getCid());
        if (config == null) CollectActivity.start(this, item.getVodName());
        else if (item.getCid() != VodConfig.getCid()) loadConfig(config, item);
        else VideoActivity.start(this, item.getSiteKey(), item.getVodId(), item.getVodName(), item.getVodPic());
    }

    @Override
    public void onItemDelete(Keep item) {
        mAdapter.remove(item.delete(), () -> {
            if (mAdapter.getItemCount() == 0) mAdapter.setDelete(false);
        });
    }

    @Override
    public boolean onLongClick() {
        mAdapter.setDelete(true);
        return true;
    }

    @Override
    protected void onBackInvoked() {
        if (mAdapter.isDelete()) mAdapter.setDelete(false);
        else super.onBackInvoked();
    }

    @Override
    protected void onDestroy() {
        hideProgress();
        super.onDestroy();
    }
}
