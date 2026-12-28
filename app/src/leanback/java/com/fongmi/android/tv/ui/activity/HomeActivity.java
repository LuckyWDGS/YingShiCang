package com.fongmi.android.tv.ui.activity;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.annotation.NonNull;
import androidx.core.splashscreen.SplashScreen;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.DiffCallback;
import androidx.leanback.widget.ItemBridgeAdapter;
import androidx.leanback.widget.ListRow;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.GridLayoutManager;
import android.graphics.Rect;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.Updater;
import com.fongmi.android.tv.maintenance.UpdateNotice;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Func;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityHomeBinding;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.diagnostics.StartupGuard;
import com.fongmi.android.tv.event.CastEvent;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.follow.FollowChecker;
import com.fongmi.android.tv.follow.FollowCheckScope;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.service.DLNARendererService;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.ui.custom.CustomRowPresenter;
import com.fongmi.android.tv.ui.custom.CustomSelector;
import com.fongmi.android.tv.ui.custom.CustomTitleView;
import com.fongmi.android.tv.ui.dialog.SiteDialog;
import com.fongmi.android.tv.ui.presenter.FuncPresenter;
import com.fongmi.android.tv.ui.presenter.HeaderPresenter;
import com.fongmi.android.tv.ui.presenter.HistoryPresenter;
import com.fongmi.android.tv.ui.presenter.ProgressPresenter;
import com.fongmi.android.tv.ui.presenter.VodPresenter;
import com.fongmi.android.tv.ui.presenter.DiscoveryPresenter;
import com.fongmi.android.tv.ui.custom.HomeWeather;
import com.fongmi.android.tv.utils.Clock;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import okhttp3.Call;
import okhttp3.Response;
import java.io.IOException;
import java.util.Map;

public class HomeActivity extends EntryActivity implements CustomTitleView.Listener, VodPresenter.OnClickListener, FuncPresenter.OnClickListener, HistoryPresenter.OnClickListener {

    private static final DiffCallback<Object> HISTORY_DIFF = new DiffCallback<>() {
        @Override public boolean areItemsTheSame(@NonNull Object oldItem, @NonNull Object newItem) {
            return oldItem instanceof History item && newItem instanceof History other ? item.isSameItem(other) : oldItem.equals(newItem);
        }

        @Override public boolean areContentsTheSame(@NonNull Object oldItem, @NonNull Object newItem) {
            return !(oldItem instanceof History item) || !(newItem instanceof History other) || item.isSameContent(other);
        }
    };

    private ActivityHomeBinding mBinding;
    private ArrayObjectAdapter mAdapter;
    private HistoryPresenter mPresenter;
    private SiteViewModel mViewModel;
    private Clock mClock;
    private HomeWeather mWeather;
    private com.fongmi.android.tv.ui.custom.HomeDiscovery discovery;
    private boolean mInitialFocus = true;
    private boolean mResumed;
    // The icon of the 更新 shortcut, there only while a newer release waits; its arrow moves while Home is resumed.
    // The version the 更新 shortcut was last built for, "" for none.
    private String mUpdateShown = "";
    private final Runnable mUpdateObserver = this::updateShortcut;
    private String mHistoryReturnKey;
    // 历史 was opened with the remote and no key was pressed since: the box goes to the film seen last (user 2026-12-28).
    private boolean mHistoryOpened;
    private int mHistoryFocusGeneration;
    private ViewTreeObserver.OnPreDrawListener mHistoryFocusRestore;

    private Site getHome() {
        return VodConfig.get().getHome();
    }

    private Config getConfig() {
        return VodConfig.get().getConfig();
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityHomeBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.getAction() == null) returnHome();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        SplashScreen.installSplashScreen(this);
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mClock = Clock.create(mBinding.clock).format("yyyy年M月d日 HH:mm");
        mWeather = new HomeWeather(this, mBinding.weather, mBinding.weatherInfo, mBinding.weatherIcon);
        mBinding.progressLayout.showProgress();
        // No notification prompt on the TV (user 2026-11-16): on Android 13+ it showed on every cold start
        // until refused twice (Back is not a refusal), held Home's start-up behind it, and the TV needs no
        // notification to work (the cast service runs without one; update progress is in its dialog).
        DLNARendererService.start(this);
        // Only records a newer GitHub release for the hint on 设置; no update window at launch (user 2026-11-20).
        Updater.create().start(this);
        setRecyclerView();
        setViewModel();
        setFunc();
        initConfig();
        setTitle();
        setLogo();
        discovery = new com.fongmi.android.tv.ui.custom.HomeDiscovery(this, mBinding, this::renderDiscovery, this::getHistory);
    }

    @Override
    protected void initEvent() {
        mBinding.title.setListener(this);
        mBinding.recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView recycler, int dx, int dy) {
                if (dy <= 0 || discovery == null) return;
                discovery.cardsScrolled();
                recycler.post(discovery::loadNearEnd);
            }
        });
    }

    @SuppressLint("RestrictedApi")
    private void setRecyclerView() {
        CustomSelector selector = new CustomSelector();
        selector.addPresenter(Integer.class, new HeaderPresenter());
        selector.addPresenter(String.class, new ProgressPresenter());
        selector.addPresenter(Vod.class, new DiscoveryPresenter(this, false,
                () -> discovery != null && discovery.isHome(),
                () -> discovery != null && discovery.isAiDrama()));
        selector.addPresenter(ListRow.class, new CustomRowPresenter(16), VodPresenter.class);
        selector.addPresenter(History.class, mPresenter = new HistoryPresenter(this));
        mBinding.recycler.setAdapter(new ItemBridgeAdapter(mAdapter = new ArrayObjectAdapter(selector)));
        GridLayoutManager layout = new GridLayoutManager(this, 5) {
            @Override
            public boolean requestChildRectangleOnScreen(RecyclerView parent, View child, Rect rect, boolean immediate, boolean focusedChildVisible) {
                return super.requestChildRectangleOnScreen(parent, child, rect,
                        immediate || mBinding.recycler.isHoldingDirection(), focusedChildVisible);
            }
        };
        // Card height follows the viewport when the Home headers appear/disappear.
        layout.setMeasurementCacheEnabled(false);
        layout.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return position < mAdapter.size() && isCard(mAdapter.get(position)) ? 1 : 5;
            }
        });
        // Without the caches every layout recounts spans from position 0, which grows with each discovery page.
        // GridLayoutManager invalidates them on every adapter change.
        layout.getSpanSizeLookup().setSpanIndexCacheEnabled(true);
        layout.getSpanSizeLookup().setSpanGroupIndexCacheEnabled(true);
        mBinding.recycler.setLayoutManager(layout);
        mBinding.recycler.setItemAnimator(null);
        mBinding.recycler.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull Rect out, @NonNull View view, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
                int position = parent.getChildAdapterPosition(view);
                if (position < 0 || position >= mAdapter.size()) return;
                int gap = ResUtil.dp2px(12);
                out.bottom = gap;
                if (isCard(mAdapter.get(position))) {
                    int column = layout.getSpanSizeLookup().getSpanIndex(position, 5);
                    out.left = column * gap / 5;
                    out.right = gap - (column + 1) * gap / 5;
                }
            }
        });
    }

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(SiteViewModel.class);
    }

    private static boolean isCard(Object item) {
        return item instanceof Vod || item instanceof History;
    }

    private void renderDiscovery(List<Vod> items) {
        cancelHistoryFocus(true);
        // A hidden history row must not leave another category in delete mode.
        if (mPresenter.isDelete()) setHistoryDelete(false);
        int offset = 0;
        // Append pages without removing existing view holders: focus and scroll stay put.
        int existing = Math.max(0, mAdapter.size() - offset);
        boolean prefix = !items.isEmpty() && existing > 0 && items.size() >= existing;
        for (int i = 0; prefix && i < existing; i++) prefix = mAdapter.get(offset + i) == items.get(i);
        if (prefix) {
            if (items.size() > existing) mAdapter.addAll(mAdapter.size(), items.subList(existing, items.size()));
        } else {
            mAdapter.clear();
            mAdapter.addAll(mAdapter.size(), items);
        }
    }

    private void setTitle() {
        // Until the config loads there is no home site, so the title showed the config's name and
        // switched to the site's a few seconds later (user 2026-10-25: the text changed on entering
        // Home). The site name this config showed last time fills the gap.
        String key = "home_title_" + getConfig().getId(), home = getHome().getName();
        if (!TextUtils.isEmpty(home)) com.github.catvod.utils.Prefers.put(key, home);
        else home = com.github.catvod.utils.Prefers.getString(key);
        List<String> items = Arrays.asList(home, getConfig().getName(), getString(R.string.app_name));
        Optional<String> optional = items.stream().filter(s -> !TextUtils.isEmpty(s)).findFirst();
        optional.ifPresent(s -> mBinding.title.setText(s));
    }

    private void initConfig() {
        // Start from the saved copy when there is a recent one; the address is checked in the background.
        VodConfig.get().init().preferSaved().load(getCallback());
        LiveConfig.get().init().load();
        WallConfig.get().init();
    }

    private Callback getCallback() {
        return new Callback() {
            @Override
            public void start() {
                if (discovery != null) discovery.configChanged();
            }

            @Override
            public void success() {
                showContent();
            }

            @Override
            public void error(String msg) {
                if (StartupGuard.paused() && !TextUtils.isEmpty(getConfig().getUrl())) showPaused();
                else Notify.show(msg);
                showContent();
            }
        };
    }

    /**
     * Two launches in a row ended while this configuration loaded: it loads again only when asked. When the
     * load the user asked for ended the same way, the message says so and points at changing the configuration.
     */
    /** 更换配置: the lines there are to pick from (another hand-added one, a catalog's), else the add dialog. */
    private void changeConfig() {
        boolean others = !com.fongmi.android.tv.source.CatalogStore.isEmpty() || Config.getAll(0).size() > 1;
        if (others) com.fongmi.android.tv.ui.dialog.SourceLineDialog.showOn(this);
        else com.fongmi.android.tv.ui.dialog.SourceConfigDialog.showOn(this);
    }

    private void showPaused() {
        if (isFinishing() || isDestroyed() || pausedDialog != null && pausedDialog.isShowing()) return;
        pausedDialog = new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.config_paused_title)
                .setMessage(StartupGuard.retryFailed() ? R.string.config_paused_after_retry : R.string.config_paused_after_crashes)
                .setNeutralButton(R.string.config_paused_change, (dialog, which) -> changeConfig())
                .setNegativeButton(R.string.config_paused_later, null)
                .setPositiveButton(R.string.config_paused_reload, (dialog, which) -> VodConfig.get().init().load(getCallback()))
                .show();
        // A remote needs a focused button to start from, also after a touch (LDPlayer started on the leftmost one).
        android.widget.Button reload = pausedDialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
        reload.setFocusableInTouchMode(true);
        reload.requestFocus();
    }

    private androidx.appcompat.app.AlertDialog pausedDialog;

    private void showContent() {
        mBinding.progressLayout.showContent();
        onLoaded();
        setFocus();
        // Opened while the cards were still hidden behind the start.
        if (mHistoryOpened) getHistory();
    }

    private void setFocus() {
        mBinding.title.setSelected(true);
        App.post(() -> mBinding.title.setFocusable(true), 500);
        // Not from a tab the user has gone to meanwhile, and out of its open filter panel, into the cards behind it.
        if (mInitialFocus && !mBinding.recycler.isInTouchMode() && (discovery == null || discovery.restsOnHome())) mBinding.recycler.requestFocus();
        mInitialFocus = false;
    }

    /** Starts the home source and its plugin; Home shows none of the answer, the source's own page asks for itself (VodActivity). */
    private void getVideo() {
        mViewModel.homeContent();
    }

    private void setFunc() {
        List<Func> items = new ArrayList<>();
        items.add(Func.create(R.string.home_recent));
        if (LiveConfig.hasUrl()) items.add(Func.create(R.string.home_live));
        items.add(Func.create(R.string.home_search));
        items.add(Func.create(R.string.home_config));
        items.add(Func.create(R.string.home_lines));
        items.add(Func.create(R.string.home_keep));
        items.add(Func.create(R.string.home_push));
        items.add(Func.create(R.string.home_setting));
        // Its own shortcut after 设置 while a newer release waits, gone otherwise (user 2026-11-29).
        mUpdateShown = UpdateNotice.available();
        if (!mUpdateShown.isEmpty()) items.add(Func.create(R.string.home_update));
        View focused = mBinding.actions.findFocus();
        Object focusTag = focused == null ? null : focused.getTag();
        mBinding.actions.removeAllViews();
        for (int i = 0; i < items.size(); i++) {
            Func item = items.get(i);
            var button = com.fongmi.android.tv.databinding.AdapterFuncBinding.inflate(getLayoutInflater(), mBinding.actions, false);
            var params = new android.widget.LinearLayout.LayoutParams(0, ResUtil.dp2px(44), 1);
            button.getRoot().setId(View.generateViewId());
            button.getRoot().setBackgroundResource(R.drawable.home_shortcut);
            button.text.setTextSize(16);
            button.text.setTextColor(androidx.core.content.ContextCompat.getColorStateList(this, R.color.tv_shortcut_text));
            button.text.setDuplicateParentStateEnabled(true);
            button.icon.setDuplicateParentStateEnabled(true);
            button.icon.setImageTintList(androidx.core.content.ContextCompat.getColorStateList(this, R.color.tv_shortcut_text));
            button.icon.getLayoutParams().width = ResUtil.dp2px(22);
            button.icon.getLayoutParams().height = ResUtil.dp2px(22);
            params.setMarginEnd(i == items.size() - 1 ? 0 : ResUtil.dp2px(12));
            button.getRoot().setLayoutParams(params); button.getRoot().setTag(item.getResId());
            button.text.setText(item.getText());
            button.icon.setImageResource(item.getResId() == R.string.home_setting ? R.drawable.ic_home_settings_outline
                    : item.getResId() == R.string.home_live ? R.drawable.ic_home_tv_outline : item.getDrawable());
            button.getRoot().setSelected(discovery != null && discovery.isHistory() && item.getResId() == R.string.home_recent);
            button.getRoot().setOnClickListener(view -> onItemClick(item));
            if (item.getResId() == R.string.home_update) {
                // An icon only, as wide as it is tall: the user did not want a whole shortcut's width taken
                // (2026-11-29). Drawn as the others are, the same dark fill and the same line icon; only the
                // icon is the lighter of the two greys, so it reads as the one thing waiting (2026-11-30: the
                // white square with a filled download arrow matched nothing else in the row).
                params.width = ResUtil.dp2px(44);
                params.weight = 0;
                button.text.setVisibility(View.GONE);
                button.icon.setImageTintList(androidx.core.content.ContextCompat.getColorStateList(this, R.color.tv_shortcut_update_text));
                button.getRoot().setContentDescription(getString(R.string.home_update) + "，新版本 " + mUpdateShown);
            }
            mBinding.actions.addView(button.getRoot());
            if (Integer.valueOf(item.getResId()).equals(focusTag)) button.getRoot().requestFocus();
        }
        wireShortcutFocus();
        if (discovery != null) discovery.shortcutsChanged();
    }

    /**
     * The 更新 shortcut follows the newest version the check has seen: the row is built again when one
     * appears or goes. Picking it opens the update window and the download starts by itself; Back or 取消
     * there ends it (user 2026-11-29). Before it the hint sat on 设置: a bare dot, a 新版本 corner badge, an
     * arrow bubble, a round download icon (2026-11-21), then a 新版本 tag with a moving arrow (3.6.7); the
     * user wanted a button of its own that updates, not a pointer to Settings. That button was first a light
     * square with a dropping download arrow (3.6.8, 3.6.9) and is now drawn like its neighbours. The first
     * time a version is seen, Home also says so once in the line at the bottom of the screen.
     */
    private void updateShortcut() {
        String version = UpdateNotice.available();
        if (!version.equals(mUpdateShown)) setFunc();
        // A moment later: in the first onResume the window is not attached yet, and the line would come out as a system toast.
        mBinding.actions.removeCallbacks(mAnnounceUpdate);
        if (!version.isEmpty() && mResumed) mBinding.actions.postDelayed(mAnnounceUpdate, 1500);
    }

    private final Runnable mAnnounceUpdate = this::announceUpdate;

    private void announceUpdate() {
        String version = UpdateNotice.available();
        if (!mResumed || version.isEmpty() || isFinishing() || isDestroyed()) return;
        // Said once and never again, so not in the place of another line, such as why a title did not open.
        if (Notify.isShowing()) {
            mBinding.actions.postDelayed(mAnnounceUpdate, 3000);
            return;
        }
        if (UpdateNotice.announce(version)) Notify.show(getString(R.string.update_found_notice, version));
    }

    /** The shortcut row is its own horizontal loop; never let FocusFinder jump to the tabs. */
    private void wireShortcutFocus() {
        int count = mBinding.actions.getChildCount();
        for (int i = 0; i < count; i++) {
            View action = mBinding.actions.getChildAt(i);
            action.setNextFocusLeftId(mBinding.actions.getChildAt((i + count - 1) % count).getId());
            action.setNextFocusRightId(mBinding.actions.getChildAt((i + 1) % count).getId());
            action.setNextFocusUpId(mBinding.home.getId());
            action.setNextFocusDownId(mBinding.recycler.getId());
        }
    }

    /** History fills the same five-column grid as Home and scrolls down the same way (user 2026-11-05). */
    private void getHistory() {
        if (discovery != null && !discovery.isHistory()) {
            cancelHistoryFocus(true);
            return;
        }
        String focusedKey = mHistoryReturnKey != null ? mHistoryReturnKey : getFocusedHistoryKey();
        boolean showingHistory = mAdapter.size() > 0 && Integer.valueOf(R.string.home_history).equals(mAdapter.get(0));
        if (!showingHistory) mAdapter.clear();
        List<History> items = History.get();
        mPresenter.setWatched(FollowChecker.watched(items));
        List<Object> rows = new ArrayList<>(items.size() + 1);
        rows.add(R.string.home_history);
        rows.addAll(items);
        // Ordinary progress events keep the cards in place, so scroll and focus stay put.
        mAdapter.setItems(rows, HISTORY_DIFF);
        redrawUpdated();
        if (items.isEmpty()) mPresenter.setDelete(false);
        if (focusedKey == null && mHistoryOpened && !items.isEmpty()) focusedKey = items.get(0).getKey();
        if (mResumed && focusedKey != null) restoreHistoryFocus(focusedKey);
    }

    // The marks the titles were last drawn with (有更新, 新出第2季). They are not part of a history row, so a card whose row did not
    // change kept its old label until the page was opened again (a follow round ending, or the title
    // being opened, while history is on screen).
    private final java.util.Map<String, String> mUpdatedShown = new java.util.HashMap<>();

    private void redrawUpdated() {
        java.util.Map<String, String> now = new java.util.HashMap<>();
        for (int i = 0; i < mAdapter.size(); i++) {
            if (!(mAdapter.get(i) instanceof History item)) continue;
            String mark = mPresenter.getMark(item);
            now.put(item.getKey(), mark);
            if (!mark.equals(mUpdatedShown.getOrDefault(item.getKey(), ""))) mAdapter.notifyArrayItemRangeChanged(i, 1);
        }
        mUpdatedShown.clear();
        mUpdatedShown.putAll(now);
    }

    private String getFocusedHistoryKey() {
        View focused = mBinding.recycler.getFocusedChild();
        RecyclerView.ViewHolder holder = focused == null ? null : mBinding.recycler.findContainingViewHolder(focused);
        return holder instanceof ItemBridgeAdapter.ViewHolder bridge && bridge.getItem() instanceof History item ? item.getKey() : null;
    }

    private int findHistoryPosition(String key) {
        for (int i = 0; i < mAdapter.size(); i++) {
            if (mAdapter.get(i) instanceof History item && key.equals(item.getKey())) return i;
        }
        return RecyclerView.NO_POSITION;
    }

    private boolean canRestoreHistoryFocus(int generation) {
        return mResumed && generation == mHistoryFocusGeneration && !isFinishing() && !isDestroyed()
                && discovery != null && discovery.isHistory();
    }

    private void cancelHistoryFocus(boolean clearReturn) {
        mHistoryFocusGeneration++;
        if (mHistoryFocusRestore != null) {
            mBinding.recycler.getViewTreeObserver().removeOnPreDrawListener(mHistoryFocusRestore);
            mHistoryFocusRestore = null;
        }
        if (clearReturn) mHistoryReturnKey = null;
    }

    private void restoreHistoryFocus(String key) {
        cancelHistoryFocus(false);
        if (findHistoryPosition(key) == RecyclerView.NO_POSITION) {
            mHistoryReturnKey = null;
            return;
        }
        int generation = mHistoryFocusGeneration;
        // Wait for the diff/outer row to be laid out, then select the watched
        // identity at its new time-descending position, rather than its old index.
        mHistoryFocusRestore = new ViewTreeObserver.OnPreDrawListener() {
            private boolean scrolled;

            @Override public boolean onPreDraw() {
                int position = findHistoryPosition(key);
                RecyclerView.ViewHolder holder = position == RecyclerView.NO_POSITION ? null : mBinding.recycler.findViewHolderForAdapterPosition(position);
                // A card scrolled out has no view yet: bring it in and take focus on the next frame.
                if (holder == null && position != RecyclerView.NO_POSITION && canRestoreHistoryFocus(generation) && !scrolled) {
                    scrolled = true;
                    mBinding.recycler.scrollToPosition(position);
                    return true;
                }
                mBinding.recycler.getViewTreeObserver().removeOnPreDrawListener(this);
                if (mHistoryFocusRestore == this) mHistoryFocusRestore = null;
                // Behind the start the cards are laid out but not to be seen: a hidden card took the focus, and OK its film.
                if (!canRestoreHistoryFocus(generation) || holder == null || !mBinding.recycler.isShown()) return true;
                holder.itemView.requestFocus();
                mHistoryReturnKey = null;
                return true;
            }
        };
        mBinding.recycler.getViewTreeObserver().addOnPreDrawListener(mHistoryFocusRestore);
        mBinding.recycler.invalidate();
    }

    private void setHistoryDelete(boolean delete) {
        mPresenter.setDelete(delete);
        mAdapter.notifyArrayItemRangeChanged(0, mAdapter.size());
    }

    /** A second long press used to clear everything at once, where one held a little too long was enough. */
    private void askClearHistory() {
        // That of the cards on screen: a configuration that is just being loaded is not it.
        int cid = mAdapter.size() > 1 && mAdapter.get(1) instanceof History item ? item.getCid() : VodConfig.getCid();
        long revision = VodConfig.getDiscoveryRevision();
        android.widget.Button cancel = new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("清空全部观看历史？")
                .setMessage("当前配置的观看记录和进度都会删除，不能撤回。只删一部的话，选中它按确认键。")
                .setNegativeButton("取消", null).setPositiveButton("清空", (d, w) -> clearHistory(cid, revision))
                .show().getButton(android.app.AlertDialog.BUTTON_NEGATIVE);
        // Opened by a finger's long press, the remote's next key has to find it (as in RestoreDialog).
        cancel.setFocusableInTouchMode(true);
        cancel.requestFocus();
    }

    private void clearHistory(int cid, long revision) {
        // Another configuration since the question, or this one again with what a phone sent along: not what was asked about.
        if (cid != VodConfig.getCid() || revision != VodConfig.getDiscoveryRevision()) {
            if (mPresenter.isDelete()) setHistoryDelete(false);
            getHistory();
            return;
        }
        History.clear(cid);
        mPresenter.setDelete(false);
        mAdapter.removeItems(1, mAdapter.size() - 1);
        if (discovery != null) discovery.focusCurrentTab();
    }

    private int getDoubanIndex() {
        return mAdapter.indexOf(R.string.home_douban) + 1;
    }

    private void returnHome() {
        mHistoryOpened = false;
        cancelHistoryFocus(true);
        mBinding.recycler.stopScroll();
        if (discovery != null && !discovery.isHome()) {
            boolean cards = mBinding.recycler.hasFocus() && !mBinding.recycler.isInTouchMode();
            discovery.home();
            // The card that had the focus goes, and what the focus fell to could be the title, where Left/Right change the home source.
            if (cards) discovery.focusCurrentTab();
        }
        mBinding.recycler.scrollToPosition(0);
        if (mPresenter.isDelete()) setHistoryDelete(false);
    }

    private void setLogo() {
        ImgUtil.logo(mBinding.logo);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        switch (event.type()) {
            case VOD_LOADING:
                // The cards of the history go until the configuration is there: the focus waits on the tab, not on whatever is left.
                if (discovery != null && discovery.isHistory() && mBinding.recycler.hasFocus() && !mBinding.recycler.isInTouchMode()) {
                    mHistoryOpened = true;
                    discovery.focusCurrentTab();
                }
                if (discovery != null) discovery.configChanged();
                break;
            case VOD:
                // Also when another load came in the place of the one at the start, whose callback says nothing then.
                showContent();
                RefreshEvent.history();
                RefreshEvent.home();
                setLogo();
                break;
            case COMMON:
                setFunc();
                break;
            case BOOT:
                LiveActivity.start(this);
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        switch (event.getType()) {
            case HOME:
                if (discovery != null) discovery.configChanged();
                getVideo();
                if (discovery != null) discovery.configReady();
                setTitle();
                if (mResumed) com.fongmi.android.tv.resource.SourceWarmup.resume();
                break;
            case HISTORY:
                getHistory();
                break;
            case SIZE:
                getVideo();
                getHistory();
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onServerEvent(ServerEvent event) {
        switch (event.type()) {
            case SEARCH:
                SearchActivity.start(this, event.text());
                break;
            case PUSH:
                VideoActivity.push(this, event.text());
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onCastEvent(CastEvent event) {
        if (VodConfig.get().getConfig().equals(event.config())) {
            VideoActivity.cast(this, event.history());
        } else {
            com.fongmi.android.tv.source.SourceManager.open(event.config(), getCallback(event));
        }
    }

    private Callback getCallback(CastEvent event) {
        return new Callback() {
            @Override
            public void success() {
                onCastEvent(event);
            }

            @Override
            public void error(String msg) {
                Notify.show(msg);
            }
        };
    }

    @Override
    public void onItemClick(Func item) {
        if (item.getResId() == R.string.home_recent) openHistory();
        else if (item.getResId() == R.string.home_live) LiveActivity.start(this);
        else if (item.getResId() == R.string.home_keep) KeepActivity.start(this);
        else if (item.getResId() == R.string.home_push) PushActivity.start(this);
        else if (item.getResId() == R.string.home_search) SearchActivity.start(this);
        else if (item.getResId() == R.string.home_setting) SettingActivity.start(this);
        else if (item.getResId() == R.string.home_update) Updater.create().downloadNow().start(this);
        else if (item.getResId() == R.string.home_config) com.fongmi.android.tv.ui.dialog.SourceConfigDialog.showOn(this);
        else if (item.getResId() == R.string.home_lines) com.fongmi.android.tv.ui.dialog.SourceLineDialog.showOn(this);
    }

    @Override
    public void onItemClick(Vod item) {
        Site origin = item.getSite();
        if (origin != null) {
            // Site.equals uses its key; an identical key in a replacement config is a different origin.
            boolean current = VodConfig.get().getSites().stream().anyMatch(site -> site == origin)
                    && discovery != null && discovery.isCurrentSource(item);
            if (!current) {
                Notify.show("站源已变更，请重新筛选");
                return;
            }
            if (item.isAction()) mViewModel.action(origin.getKey(), item.getAction());
            else if (origin.isIndex()) CollectActivity.startForCard(this, item.getName(), item.getYear(), true);
            else VideoActivity.start(this, origin.getKey(), item.getId(), item.getName(), item.getPic());
        } else if (item.getAction().startsWith("search:")) CollectActivity.startForCard(this, item.getAction().substring("search:".length()), item.getYear(), true);
        else if (item.isAction()) mViewModel.action(getHome().getKey(), item.getAction());
        else if (getHome().isIndex()) CollectActivity.startForCard(this, item.getName(), item.getYear(), true);
        else VideoActivity.start(this, getHome().getKey(), item.getId(), item.getName(), item.getPic());
    }

    @Override
    public boolean onLongClick(Vod item) {
        if (item.isAction()) return false;
        CollectActivity.startForCard(this, item.getName(), item.getYear(), true);
        return true;
    }

    private void openHistory() {
        if (discovery == null) return;
        mHistoryOpened = !mBinding.recycler.isInTouchMode();
        discovery.history();
    }

    @Override
    public void onItemClick(History item) {
        // A return bookmark belongs only to a remotely focused history card.
        // Background saves and clicks elsewhere must never pull focus off tabs.
        if (!mBinding.recycler.isInTouchMode() && item.getKey().equals(getFocusedHistoryKey())) mHistoryReturnKey = item.getKey();
        VideoActivity.startFull(this, item.getSiteKey(), item.getVodId(), item.getVodName(), item.getVodPic());
    }

    @Override
    public void onItemDelete(History item) {
        int position = mAdapter.indexOf(item);
        mAdapter.remove(item.forget());
        // With the second season gone from the history, the card of the first has to say that there is one.
        List<History> left = new ArrayList<>();
        for (int i = 0; i < mAdapter.size(); i++) if (mAdapter.get(i) instanceof History other) left.add(other);
        mPresenter.setWatched(FollowChecker.watched(left));
        redrawUpdated();
        if (mAdapter.size() > 1) {
            // The card that had focus is gone: the one taking its place gets it.
            if (mAdapter.get(Math.min(position, mAdapter.size() - 1)) instanceof History next) restoreHistoryFocus(next.getKey());
            return;
        }
        mPresenter.setDelete(false);
        if (discovery != null) discovery.focusCurrentTab();
    }

    @Override
    public boolean onLongClick() {
        if (mPresenter.isDelete()) askClearHistory();
        else setHistoryDelete(true);
        return true;
    }

    @Override
    public void showDialog() {
        SiteDialog.create().choose().show(this);
    }

    @Override
    public void onRefresh() {
        getVideo();
    }

    @Override
    public void setSite(Site item) {
        VodConfig.get().setHome(item);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        com.fongmi.android.tv.diagnostics.ExternalControl.key(this, event);
        if (discovery != null && discovery.repeated(event)) return true;
        // A key without a name is nobody's press: some TVs send them all the time (PressGuard).
        if (KeyUtil.isActionDown(event) && event.getKeyCode() != KeyEvent.KEYCODE_UNKNOWN) {
            mHistoryOpened = false;
            cancelHistoryFocus(true);
        }
        // MENU opens the filters of a tab that has some (user 2026-12-23), the source list on 主页 and in 历史. A long
        // press that the system takes for itself ends in a cancelled release.
        if (KeyUtil.isMenuKey(event) && !event.isCanceled() && (discovery == null || !discovery.menu())) showDialog();
        if (discovery != null && (discovery.upFromCards(event) || discovery.down(event))) return true;
        // Down from the title lands on the open tab (主页 where the title shows), not the first card (user 2026-10-25).
        if (KeyUtil.isActionDown(event) && KeyUtil.isDownKey(event) && getCurrentFocus() == mBinding.title && discovery != null) {
            discovery.focusCurrentTab();
            mBinding.title.playSoundEffect(android.view.SoundEffectConstants.NAVIGATION_DOWN);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            mHistoryOpened = false;
            cancelHistoryFocus(true);
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mResumed = true;
        mClock.start();
        mWeather.refresh();
        if (discovery != null) discovery.setActive(true);
        if (mHistoryReturnKey != null || mHistoryOpened) getHistory();
        com.fongmi.android.tv.resource.SourceWarmup.resume();
        DLNARendererService.start(this);
        FollowChecker.resume(Notify::show);
        UpdateNotice.observe(mUpdateObserver);
        updateShortcut();
    }

    @Override
    protected void onPause() {
        mResumed = false;
        UpdateNotice.unobserve(mUpdateObserver);
        mBinding.actions.removeCallbacks(mAnnounceUpdate);
        com.fongmi.android.tv.resource.SourceWarmup.pause();
        cancelHistoryFocus(false);
        super.onPause();
        mClock.stop();
        mWeather.stop();
        if (discovery != null) discovery.setActive(false);
        FollowChecker.pause();
    }

    @Override
    protected void onBackInvoked() {
        cancelHistoryFocus(true);
        if (discovery != null && discovery.closeFilters()) {
            return;
        } else if (mBinding.progressLayout.isProgress()) {
            showContent();
        } else if (mPresenter.isDelete()) {
            setHistoryDelete(false);
        } else if (discovery != null && !discovery.isHome()) {
            returnHome();
        } else if (mBinding.recycler.canScrollVertically(-1)) {
            returnHome();
        } else {
            if (PlaybackService.isRunning()) Util.moveToBackground(this);
            else super.onBackInvoked();
        }
    }

    @Override
    public void finish() {
        // Some source plugins close the foreground Activity from detailContent.
        // A background episode check must not dismiss Home on the user's behalf.
        if (FollowCheckScope.isActive()) {
            DiagnosticLog.write(this, "follow_ui_blocked", "action=finish");
            return;
        }
        super.finish();
    }

    @Override
    protected void close() {
        DLNARendererService.stop(this);
        super.close();
    }

    @Override
    protected void onDestroy() {
        cancelHistoryFocus(true);
        if (discovery != null) discovery.cancel();
        super.onDestroy();
    }
}
