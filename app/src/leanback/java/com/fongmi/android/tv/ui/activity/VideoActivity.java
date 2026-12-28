package com.fongmi.android.tv.ui.activity;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.style.ClickableSpan;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.inspector.WindowInspector;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.leanback.widget.OnChildViewHolderSelectedListener;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.ui.PlayerSeekView;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.bumptech.glide.request.transition.Transition;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Parse;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.cloudlogin.CloudLoginChooser;
import com.fongmi.android.tv.databinding.ActivityVideoBinding;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.follow.FollowChecker;
import com.fongmi.android.tv.impl.CustomTarget;
import com.fongmi.android.tv.model.VideoViewModel;
import com.fongmi.android.tv.playback.MediaSeekPolicy;
import com.fongmi.android.tv.playback.PlaybackAction;
import com.fongmi.android.tv.playback.PlaybackIntent;
import com.fongmi.android.tv.playback.PlaybackReset;
import com.fongmi.android.tv.playback.PlaybackResult;
import com.fongmi.android.tv.playback.vod.DanmakuSession;
import com.fongmi.android.tv.playback.vod.VodDetailResult;
import com.fongmi.android.tv.playback.vod.VodPlayRequest;
import com.fongmi.android.tv.playback.vod.VodQualityPreference;
import com.fongmi.android.tv.playback.vod.VodPlaybackController;
import com.fongmi.android.tv.playback.vod.VodPlaybackHost;
import com.fongmi.android.tv.playback.vod.VodPlaybackMedia;
import com.fongmi.android.tv.player.media.PlaySpec;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.search.SeasonTitles;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.SpeedSetting;
import com.fongmi.android.tv.ui.adapter.EpisodeAdapter;
import com.fongmi.android.tv.ui.adapter.EpisodeRangeAdapter;
import com.fongmi.android.tv.ui.adapter.FlagAdapter;
import com.fongmi.android.tv.ui.adapter.QuickAdapter;
import com.fongmi.android.tv.ui.custom.CustomKeyDownVod;
import com.fongmi.android.tv.ui.custom.CustomMovement;
import com.fongmi.android.tv.ui.custom.EpisodeGridView;
import com.fongmi.android.tv.ui.episode.DetailRows;
import com.fongmi.android.tv.ui.episode.EpisodeRanges;
import com.fongmi.android.tv.ui.dialog.ChapterDialog;
import com.fongmi.android.tv.ui.dialog.ContentDialog;
import com.fongmi.android.tv.ui.dialog.DanmakuPickDialog;
import com.fongmi.android.tv.ui.dialog.EditionDialog;
import com.fongmi.android.tv.ui.dialog.ParseDialog;
import com.fongmi.android.tv.ui.dialog.PlayerEngineDialog;
import com.fongmi.android.tv.ui.dialog.SpeedSettingDialog;
import com.fongmi.android.tv.ui.dialog.TrackDialog;
import com.fongmi.android.tv.utils.Clock;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Sniffer;
import com.fongmi.android.tv.utils.Traffic;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.android.tv.utils.Util;
import com.github.bassaer.library.MDColor;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public class VideoActivity extends PlaybackActivity implements VodPlaybackHost, CustomKeyDownVod.Listener, ParseDialog.Listener, FlagAdapter.OnClickListener, EpisodeAdapter.OnClickListener, QuickAdapter.OnClickListener, Clock.Callback {

    private ActivityVideoBinding mBinding;
    private VideoViewModel mViewModel;
    private VodPlaybackController mVod;
    private FlagAdapter mFlagAdapter;
    private EpisodeAdapter mEpisodeAdapter;
    private EpisodeRangeAdapter mRangeAdapter;
    // Extra and saved state: this page went on to another season than the one it was opened for.
    private static final String SEASON = "season";
    // The seasons are drawn and moved through as the ranges are.
    private EpisodeRangeAdapter mSeasonAdapter;
    private int mSeason = RecyclerView.NO_POSITION;
    private QuickAdapter mQuickAdapter;
    private ViewGroup.LayoutParams mFrameParams;
    private CustomKeyDownVod mKeyDown;
    private Clock mClock;
    // The time of day kept on screen in full screen (更多 → 时间 开); to the minute, so it redraws once a minute.
    private Clock mDayTime;
    private View mFocus1;
    // Full screen was entered from an episode card. The card itself may be gone by the time it is left:
    // playback moving into the next range puts other cards in the grid.
    private boolean mFocus1Episode;
    // The range the remote rests on, shown after RANGE_OPEN_MS as Home's tabs open (keys held along the
    // row open only the range they stop on).
    private int mRangeFocus = -1;
    private final Runnable mShowRange = this::showFocusedRange;
    private static final long RANGE_OPEN_MS = 250;
    // Opening a title puts the remote on its episode (the remembered one, else the first) once the episodes
    // are shown, not on the preview (user 2026-10-25).
    private boolean mEpisodeFocusPending;
    private boolean mTimeBarCenter;
    private final Traffic.Meter mNetSpeedMeter = new Traffic.Meter();
    private final Runnable mNetSpeedTick = this::tickNetSpeed;
    private boolean mStripFitPending;
    // A view the plugin put in the strip waits one message to be moved to 更多; said in the log once per screen.
    private boolean mStripTidyPending;
    private boolean mStripTidyLogged;
    private final DanmakuSession mDanmaku = new DanmakuSession(VodPlaybackMedia.danmakuSearch(), (spec, anew) -> { if (service() != null) player().syncDanmaku(spec, anew); });
    public static final int DANMAKU_LOADING = -1, DANMAKU_FAILED = -2;
    // How many comments the danmaku shown has, or how its load stands.
    private int mDanmakuCount = DANMAKU_LOADING;
    // When the playing episode's address arrived: a plugin's push is logged with its age against it.
    private long mDanmakuAt;
    // The user has turned to the plugin since then: pressed its button in the player, or had a window of its over the page.
    private boolean mPluginAsked;
    // performClick tells this one after the plugin's own listener, with or without an accessibility service.
    private final View.AccessibilityDelegate mPluginPressed = new View.AccessibilityDelegate() {
        @Override
        public void sendAccessibilityEvent(@NonNull View host, int eventType) {
            if (eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) mPluginAsked = true;
            super.sendAccessibilityEvent(host, eventType);
        }
    };
    private static final long PAUSED_HIDE_MS = java.util.concurrent.TimeUnit.MINUTES.toMillis(5);
    private View mFocus2;
    // The action-strip control that last had focus, for Up from the time bar.
    private View mStripFocus;
    // When the remote last moved along the line row. The row reports every change of its selection, the
    // app's own included (a failed line handing over, the source's fresh lines arriving in another order);
    // only a report that follows the remote is the user picking a line.
    private long mFlagKeyAt;
    private static final long FLAG_PICK_MS = 1500;
    // The space the layout leaves above the cards.
    private int mCardsTop;
    // Playback position at the first press of a run of seek keys; -1 when no seek is being built.
    private long mSeekBase = -1;
    private Runnable mR1;
    private Runnable mR2;
    private Runnable mR3;
    private Runnable mR4;
    private History mHistory;
    private boolean fullscreen;
    private boolean useParse;

    public static void push(FragmentActivity activity, String text) {
        Uri uri = UrlUtil.uri(text);
        if (FileChooser.isFileSource(uri)) FileChooser.getFileUri(uri, fileUri -> file(activity, fileUri));
        else start(activity, Sniffer.getUrl(text));
    }

    public static void file(FragmentActivity activity, Uri fileUri) {
        if (fileUri == null || activity.isFinishing() || activity.isDestroyed()) return;
        start(activity, SiteApi.PUSH, fileUri.toString(), FileUtil.getDisplayName(fileUri));
    }

    public static void cast(Activity activity, History history) {
        start(activity, history.getSiteKey(), history.getVodId(), history.getVodName(), history.getVodPic(), null, false, true);
    }

    public static void collect(Activity activity, String key, String id, String name, String pic) {
        start(activity, key, id, name, pic, null, true, false);
    }

    public static void start(Activity activity, String url) {
        start(activity, SiteApi.PUSH, url, url);
    }

    public static void start(Activity activity, String key, String id, String name) {
        start(activity, key, id, name, null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic) {
        start(activity, key, id, name, pic, null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark) {
        start(activity, key, id, name, pic, mark, false, false);
    }

    /** From 最近观看: straight into full-screen playback; Back still leads to the detail page. */
    public static void startFull(Activity activity, String key, String id, String name, String pic) {
        activity.startActivity(intent(activity, key, id, name, pic, null, false, false).putExtra("full", true));
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast) {
        activity.startActivity(intent(activity, key, id, name, pic, mark, collect, cast));
    }

    private static Intent intent(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast) {
        Intent intent = new Intent(activity, VideoActivity.class);
        intent.putExtra("collect", collect);
        intent.putExtra("cast", cast);
        intent.putExtra("mark", mark);
        intent.putExtra("name", name);
        intent.putExtra("key", key);
        intent.putExtra("id", id);
        putPic(intent, pic);
        return intent;
    }

    private static void putPic(Intent intent, String pic) {
        intent.removeExtra("pic");
        pic = ImgUtil.cache(pic);
        if (!TextUtils.isEmpty(pic)) intent.putExtra("pic", pic);
    }

    private boolean isCast() {
        return getIntent().getBooleanExtra("cast", false);
    }

    private boolean isFullStart() {
        return getIntent().getBooleanExtra("full", false);
    }

    private String getName() {
        return Objects.toString(getIntent().getStringExtra("name"), "");
    }

    private String getPic() {
        return Objects.toString(getIntent().getStringExtra("pic"), "");
    }

    private String getMark() {
        return Objects.toString(getIntent().getStringExtra("mark"), "");
    }

    private String getKey() {
        return Objects.toString(getIntent().getStringExtra("key"), "");
    }

    private String getId() {
        return Objects.toString(getIntent().getStringExtra("id"), "");
    }

    private boolean isSameVideo(Intent intent) {
        String key = Objects.toString(intent.getStringExtra("key"), "");
        String id = Objects.toString(intent.getStringExtra("id"), "");
        return TextUtils.equals(key, getKey()) && TextUtils.equals(id, getId());
    }

    @Override
    public String getHistoryKey() {
        return getKey().concat(AppDatabase.SYMBOL).concat(getId()).concat(AppDatabase.SYMBOL) + getConfigId();
    }

    /** Of the configuration the title was opened from, also with another one put in its place meanwhile. */
    private int getConfigId() {
        return mVod == null ? VodConfig.getCid() : mVod.getConfigId();
    }

    private Keep findKeep() {
        return Keep.find(getConfigId(), getHistoryKey());
    }

    private Site getSite() {
        return VodConfig.get().getSite(getKey());
    }

    private Episode getEpisode() {
        return mEpisodeAdapter.getActivated();
    }

    private int getScale() {
        return mHistory != null && mHistory.getScale() != -1 ? mHistory.getScale() : PlayerSetting.getScale();
    }

    private void setScale(int scale) {
        mVod.setScale(scale);
        mBinding.player.setResizeMode(scale);
        mBinding.control.action.scale.setText(ResUtil.getStringArray(R.array.select_scale)[scale]);
    }

    @Override
    public boolean isFromCollect() {
        return getIntent().getBooleanExtra("collect", false);
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityVideoBinding.inflate(getLayoutInflater());
    }

    @Override
    protected PlaybackService.NavigationCallback getNavigationCallback() {
        return mNavigationCallback;
    }

    @Override
    protected PlayerView getPlayerView() {
        return mBinding.player;
    }

    @Override
    protected PlayerSeekView getSeekView() {
        return mBinding.control.seek;
    }

    @Override
    protected void onServiceConnected() {
        mVod.onPlaybackServiceReady();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (TextUtils.isEmpty(intent.getStringExtra("id")) || isSameVideo(intent)) return;
        saveHistory(true);
        openTitle(intent);
    }

    private void openTitle(Intent intent) {
        // Where Android makes the page anew it is this one that is open, not the one the page was made for.
        intent.putExtra(SEASON, true);
        App.removeCallbacks(mR4);
        mVod.reset();
        // Other sources looked for or found were for the title before.
        mViewModel.stopSearch();
        renderSources(new ArrayList<>());
        setIntent(intent);
        // Not what the title before was called: a first season without a number took over 第二季 from it, in the history too.
        mBinding.name.setText(getName());
        // Of this title: the button still said 加入收藏 for the season before, and took out the one kept of this.
        checkKeepImg();
        updateNavigationKey();
        checkId();
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        Intent season = savedInstanceState == null ? null : savedInstanceState.getParcelable(SEASON);
        if (season != null) setIntent(season);
        super.initView(savedInstanceState);
        mFrameParams = mBinding.video.getLayoutParams();
        mClock = Clock.create(mBinding.widget.clock);
        mDayTime = Clock.create(mBinding.widget.dayTime).format("HH:mm");
        mKeyDown = CustomKeyDownVod.create(this);
        mR1 = this::hideControl;
        mR2 = this::updateFocus;
        mR3 = this::setTraffic;
        mR4 = this::showEmpty;
        setRecyclerView();
        setVideoView();
        setViewModel();
        setActionStrip();
        checkCast();
        checkId();
    }

    @Override
    @SuppressLint("ClickableViewAccessibility")
    protected void initEvent() {
        mBinding.keep.setOnClickListener(view -> onKeep());
        mBinding.video.setOnClickListener(view -> onVideo());
        mBinding.change.setOnClickListener(view -> CollectActivity.start(this, mBinding.name.getText().toString()));
        mBinding.content.setOnClickListener(view -> onContent());
        mBinding.reverse.setOnClickListener(view -> onRevSort());
        mBinding.control.action.text.setOnClickListener(this::onTrack);
        mBinding.control.action.audio.setOnClickListener(this::onTrack);
        mBinding.control.action.video.setOnClickListener(this::onTrack);
        mBinding.control.action.ending.setUpListener(this::onEndingAdd);
        mBinding.control.action.ending.setDownListener(this::onEndingSub);
        mBinding.control.action.opening.setUpListener(this::onOpeningAdd);
        mBinding.control.action.opening.setDownListener(this::onOpeningSub);
        // The bar gets out of the way once the next or previous episode is chosen (user 2026-10-24).
        mBinding.control.action.next.setOnClickListener(view -> { hideControl(); checkNext(); });
        mBinding.control.action.prev.setOnClickListener(view -> { hideControl(); checkPrev(); });
        linkStripToTimeBar();
        mBinding.control.action.scale.setOnClickListener(view -> onScale());
        mBinding.control.action.speed.setOnClickListener(view -> onSpeed());
        mBinding.control.action.reset.setOnClickListener(view -> onReset());
        mBinding.control.action.replay.setOnClickListener(view -> onReplay());
        mBinding.control.action.parse.setOnClickListener(view -> onParse());
        mBinding.control.action.player.setOnClickListener(view -> onPlayer());
        mBinding.control.action.decode.setOnClickListener(view -> onDecode());
        mBinding.control.action.ending.setOnClickListener(view -> onEnding());
        mBinding.control.action.repeat.setOnClickListener(view -> onRepeat());
        mBinding.control.action.stopAfter.setOnClickListener(view -> onStopAfter());
        mBinding.control.action.danmaku.setOnClickListener(view -> onDanmaku());
        mBinding.control.action.edition.setOnClickListener(view -> onEdition());
        mBinding.control.action.chapter.setOnClickListener(view -> onChapter());
        mBinding.control.action.opening.setOnClickListener(view -> onOpening());
        mBinding.control.action.more.setOnClickListener(view -> toggleMore());
        mBinding.control.action.episodes.setOnClickListener(view -> {
            hideControl();
            exitFullscreen();
            focusPlayingEpisode();
        });
        mBinding.control.action.render.setOnClickListener(view -> {
            int render = PlayerSetting.getRender() == 1 ? 0 : 1;
            PlayerSetting.putRender(render);
            mBinding.player.setRender(render);
            updateMoreLabels();
        });
        mBinding.control.action.screenInfo.setOnClickListener(view -> {
            getSharedPreferences("player_overlay", MODE_PRIVATE).edit().putBoolean("info", !isScreenInfoEnabled()).apply();
            updateMoreLabels();
            updateTopInfo();
        });
        mBinding.control.action.netSpeed.setOnClickListener(view -> {
            getSharedPreferences("player_overlay", MODE_PRIVATE).edit().putBoolean("speed", !isNetSpeedEnabled()).apply();
            updateMoreLabels();
            updateNetSpeed();
        });
        mBinding.control.action.dayTime.setOnClickListener(view -> {
            getSharedPreferences("player_overlay", MODE_PRIVATE).edit().putBoolean("time", !isDayTimeEnabled()).apply();
            updateMoreLabels();
            updateDayTime();
        });
        mBinding.control.action.danmakuPick.setOnClickListener(view -> { hideControl(); DanmakuPickDialog.show(this); });
        mBinding.control.action.speed.setOnLongClickListener(view -> onSpeedLong());
        mBinding.control.action.ending.setOnLongClickListener(view -> onEndingReset());
        mBinding.control.action.opening.setOnLongClickListener(view -> onOpeningReset());
        mBinding.video.setOnTouchListener((view, event) -> mKeyDown.onTouchEvent(view, event));
        mBinding.flag.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                if (mFlagAdapter.getItemCount() > 0 && position >= 0 && position < mFlagAdapter.getItemCount()) onFlagSelected(mFlagAdapter.get(position));
            }
        });
        mBinding.episode.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                if (child != null && mBinding.video != mFocus1) mFocus1 = child.itemView;
            }
        });
        mBinding.range.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                onRangeFocused(position);
            }
        });

    }

    private void setRecyclerView() {
        mBinding.flag.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.flag.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.flag.setAdapter(mFlagAdapter = new FlagAdapter(this));
        mBinding.episode.setAdapter(mEpisodeAdapter = new EpisodeAdapter(this));
        mCardsTop = ((ViewGroup.MarginLayoutParams) mBinding.episodeSection.getLayoutParams()).topMargin;
        mBinding.range.setHorizontalSpacing(ResUtil.dp2px(6));
        mBinding.range.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        // No change animation: it would hand a range's state to another view and drop the remote's focus.
        mBinding.range.setItemAnimator(null);
        mBinding.range.setAdapter(mRangeAdapter = new EpisodeRangeAdapter(new EpisodeRangeAdapter.Listener() {
            @Override
            public void onRangeClick(int range) {
                enterRange(range);
            }

            @Override
            public boolean onRangeDown(int range) {
                return enterRange(range);
            }

            @Override
            public void onRangeLeft() {
                mBinding.range.post(VideoActivity.this::settleRangeRow);
            }
        }));
        mBinding.season.setHorizontalSpacing(ResUtil.dp2px(6));
        mBinding.season.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.season.setItemAnimator(null);
        mBinding.season.setAdapter(mSeasonAdapter = new EpisodeRangeAdapter(new EpisodeRangeAdapter.Listener() {
            @Override
            public void onRangeClick(int season) {
                // The open one has nothing below it when it could not be opened: it is asked for again.
                if (season != mSeason || !leaveSeasons()) mVod.pickSeason(season);
            }

            @Override
            public boolean onRangeDown(int season) {
                return leaveSeasons();
            }

            @Override
            public void onRangeLeft() {
                mBinding.season.post(VideoActivity.this::settleSeasonRow);
            }
        }));
        mBinding.quick.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.quick.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.quick.setAdapter(mQuickAdapter = new QuickAdapter(this));
    }

    private void setVideoView() {
        PlayerEngineDialog.setText(mBinding.control.action.player);
        mBinding.control.action.danmaku.setVisibility(View.VISIBLE);
        updateDanmakuLabel();
        updateMoreLabels();
        for (View action : new View[]{mBinding.control.action.next, mBinding.control.action.prev,
                mBinding.control.action.reset, mBinding.control.action.replay, mBinding.control.action.episodes,
                mBinding.control.action.speed, mBinding.control.action.text, mBinding.control.action.danmaku,
                mBinding.control.action.audio, mBinding.control.action.scale, mBinding.control.action.more}) action.setNextFocusUpId(action.getId());
    }

    private void setPlaybackMode() {
        PlaybackAction.setPlaybackMode(player(), mBinding.control.action.player, mBinding.control.action.decode);
        mBinding.control.action.player.setText(engineName());
    }

    /** Without its mode, which takes two lines of a button of 更多, and after a press on 硬解/软解 beside it said the old one. */
    private String engineName() {
        return PlaybackAction.getEngineText(player()).split("[/·]")[0].trim();
    }

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(VideoViewModel.class);
        mVod = mViewModel.createPlaybackController(this);
        observeWhenServiceReady(mViewModel.getDetail(), this::onDetailObserved);
        observeWhenServiceReady(mViewModel.getSearch(), this::onSearchObserved);
        observeWhenServiceReady(mViewModel.getSearchDone(), generation -> { if (mViewModel.isCurrentSearch(generation)) mVod.onSearchFinished(); });
        observeWhenServiceReady(mViewModel.getPreload(), this::onPreloadObserved);
        observeWhenServiceReady(mViewModel.getPlayback(), this::onPlaybackObserved);
        observeWhenServiceReady(mViewModel.getSeasons(), mVod::onSeasonResult);
    }

    private void onDetailObserved(VodDetailResult result) {
        mVod.onDetailResult(result);
    }

    private void onPlaybackObserved(PlaybackResult<VodPlayRequest> result) {
        mVod.onPlaybackResult(result);
    }

    private void onPreloadObserved(PlaybackResult<VodPlayRequest> result) {
        mVod.onPreloadResult(result);
    }

    private void onSearchObserved(Result result) {
        for (Result batch : mViewModel.takeSearch()) mVod.onSearchResult(batch);
    }

    @Override
    public String getVodKey() {
        return getKey();
    }

    @Override
    public String getVodId() {
        return getId();
    }

    @Override
    public void setVodId(String id) {
        String from = getHistoryKey();
        getIntent().putExtra("id", id);
        // The film in the player is of the same title: under the old key it was no page's any more, and neither its end nor
        // a failure nor its time got here.
        if (service() != null) player().renameTitle(from, getHistoryKey());
    }

    /** The key the title in hand had until now: what was chosen for it (硬解/软解) stays. */
    private void followTitle(String from) {
        if (service() != null) player().followTitle(from, getHistoryKey());
    }

    @Override
    public String getVodName() {
        String name = mBinding.name.getText().toString();
        return name.isEmpty() ? getName() : name;
    }

    @Override
    public String getVodPic() {
        return getPic();
    }

    @Override
    public String getVodMark() {
        return getMark();
    }

    @Override
    public boolean isSiteChangeable() {
        return getSite().isChangeable();
    }

    @Override
    public boolean isHostFinishing() {
        return isFinishing() || isDestroyed();
    }

    @Override
    public boolean isPlayerReadyToSeek() {
        return player().isReadyToSeek();
    }

    @Override
    public boolean isPlayerEmpty() {
        return player().isEmpty();
    }

    @Override
    public boolean hasPlaybackSession() {
        return service() != null && isOwner() && player().hasPlaySpec();
    }

    @Override
    public boolean isFullscreenForPlayback() {
        return isFullscreen();
    }

    @Override
    public boolean isLivePlayback() {
        return service() != null && isOwner() && !player().isEmpty() && player().isLive();
    }

    @Override
    public boolean canTrackPlaybackProgress() {
        return service() != null && isOwner() && player().isVod();
    }

    @Override
    public boolean canPreloadNext() {
        return service() != null && isOwner() && player().canPreloadNext(isShortDrama());
    }

    private boolean isShortDrama() {
        Site site = getSite();
        if (site == null || site.getType() != 3) return false;
        return "csp_AiDj".equals(site.getApi()) || "csp_AiDjGuard".equals(site.getApi());
    }

    @Override
    public long getPlayerPosition() {
        return player().getPosition();
    }

    @Override
    public long getPlayerDuration() {
        return player().getDuration();
    }

    @Override
    public void usePushId(String id) {
        getIntent().putExtra("key", SiteApi.PUSH).putExtra("id", id);
    }

    @Override
    public void onPlaybackRequested() {
        showProgress();
    }

    @Override
    public void prepareSource(Vod item) {
        cancelPendingSeek();
        String from = getHistoryKey();
        getIntent().putExtra("key", item.getSiteKey());
        getIntent().putExtra("id", item.getId());
        followTitle(from);
        checkKeepImg();
        putPic(getIntent(), item.getPic());
        mBinding.scroll.scrollTo(0, 0);
        mClock.setCallback(null);
        updateNavigationKey();
        player().reset();
        player().stop();
        // The film of the source before is not this one's: with it in hand 退出播放 on the phone, or a media key, passed the page by.
        player().clear();
    }

    @Override
    public void stopPlaybackForRefresh() {
        cancelPendingSeek();
        dropHold();
        player().stop();
        player().clear();
        mClock.setCallback(null);
    }

    @Override
    public void onPlaybackRetry(boolean quiet) {
        DiagnosticLog.write(App.get(), "playback_retry", quiet ? "same_line quiet" : "same_line");
    }

    @Override
    public void resetPlaybackForError(String msg) {
        cancelPendingSeek();
        dropHold();
        PlaybackReset.afterError(player(), () -> mClock.setCallback(null));
        showError(msg);
        mDanmaku.changed();
    }

    @Override
    public void resetPlaybackForLogin(com.fongmi.android.tv.cloudlogin.DriveLogins.Notice notice) {
        cancelPendingSeek();
        dropHold();
        PlaybackReset.afterError(player(), () -> mClock.setCallback(null));
        showLogin(notice);
        renderSite();
        mDanmaku.changed();
    }

    @Override
    public void replay(long position) {
        cancelPendingSeek();
        player().replay(position);
    }

    @Override
    public void startPlayback(Result result, boolean useParse, long startPositionMs, MediaMetadata metadata) {
        cancelPendingSeek();
        renderSite();
        startPlayer(getHistoryKey(), result, useParse, getSite().getTimeout(), startPositionMs, metadata);
        player().observeCurrentPlayback(mVod.playbackObservation());
    }

    @Override
    public boolean preloadPlayback(Result result, long startPositionMs, MediaMetadata metadata) {
        return player().preload(PlaySpec.from(result, getHistoryKey(), metadata).setRefusalFinal(hasSource()), startPositionMs, isShortDrama());
    }

    /** The title is a source's, which can be asked for another address; one pushed or cast has only that. */
    private boolean hasSource() {
        return !SiteApi.PUSH.equals(getKey()) && !getIntent().getBooleanExtra("cast", false);
    }

    @Override
    protected boolean isRefusalFinal() {
        return hasSource() && mVod.isUntried();
    }

    @Override
    public void clearPreload() {
        if (service() != null && isOwner()) player().clearPreload();
    }

    @Override
    public void awaitDanmaku(History history, Episode episode) {
        mDanmaku.await(history.getVodName(), episode.getName());
    }

    @Override
    public void loadDanmaku(Result result, History history, Episode episode) {
        mDanmakuAt = android.os.SystemClock.elapsedRealtime();
        mPluginAsked = !hasWindowFocus() && isPluginWindowOver();
        // Danmaku the user switched on stays on from episode to episode, with 自动搜索 off too.
        boolean follow = isDanmakuOn() && result.getDanmaku().isEmpty();
        VodPlaybackMedia.loadDanmaku(mDanmaku, playSpec(), result, history, episode, follow);
    }

    @Override
    public void renderDetail(Vod item, History history) {
        for (TextView field : new TextView[]{mBinding.year, mBinding.area, mBinding.type,
                mBinding.site, mBinding.director, mBinding.actor}) field.setText("");
        mHistory = history;
        FollowChecker.seen(getHistoryKey(), item.getFlags());
        mBinding.progressLayout.showContent();
        mBinding.name.setText(item.getName());
        mBinding.video.requestFocus();
        mEpisodeFocusPending = true;
        App.removeCallbacks(mR4);
        setArtwork(item.getPic());
        checkKeepImg();
        setText(item);
        updateKeep();
    }

    @Override
    public void renderVodUpdate(Vod item) {
        if (!item.getId().isEmpty()) updateNavigationKey();
        // The kept copy opened the title: what came out since is on screen now, and no news for the reminder.
        FollowChecker.seen(getHistoryKey(), item.getFlags());
        renderVodMetadata(item.getName(), item.getPic());
        setText(item);
    }

    private void renderVodMetadata(String name, String pic) {
        if (name.isEmpty() && pic.isEmpty()) return;
        if (!name.isEmpty()) mBinding.name.setText(name);
        if (!pic.isEmpty()) setArtwork();
        updateKeep();
    }

    @Override
    public void renderEmptyDetail() {
        showEmpty();
    }

    @Override
    public void renderUnopened(History history) {
        App.removeCallbacks(mR4);
        mBinding.progressLayout.showContent();
        if (mBinding.name.getText().length() == 0) mBinding.name.setText(getVodName());
        if (mHistory == null) mHistory = history;
        checkKeepImg();
        if (!isFullscreen() && getCurrentFocus() == null) mBinding.video.requestFocus();
    }

    @Override
    public void renderFallbackName(String name) {
        mBinding.name.setText(name);
    }

    @Override
    public void renderFlags(List<Flag> items) {
        boolean shown = DetailRows.showsLines(items.size());
        // Asked before the row goes, which takes the remote off it at once. The cards are drawn after the lines.
        if (!shown && mBinding.flag.hasFocus()) mEpisodeFocusPending = true;
        int visibility = shown ? View.VISIBLE : View.GONE;
        mBinding.flagSection.setVisibility(visibility);
        mBinding.flag.setVisibility(visibility);
        mFlagKeyAt = 0;
        mFlagAdapter.addAll(items);
        renderSite();
        spaceCards();
        setR2Callback();
    }

    /**
     * 站源, filled in nowhere else (renderDetail empties it for another title). A title's only line has no row to
     * show its drive, so the drive and its tick stand after the source's name (user 2026-12-23): drawn with the
     * lines, and again when a login is refused or an address arrives, which both change the tick. The cell is
     * narrow; the name gives way, not the drive.
     */
    private void renderSite() {
        setText(mBinding.site, R.string.detail_site, getSite().getName());
        String drive = mFlagAdapter.getOnlyDrive();
        boolean named = isVisible(mBinding.site);
        mBinding.siteDrive.setText(named ? " · " + drive : drive);
        mBinding.siteDrive.setVisibility(drive.isEmpty() ? View.GONE : View.VISIBLE);
        mBinding.siteCell.setVisibility(named || !drive.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /**
     * The space above the cards parts them from the row over them. With one line and no ranges there is no such
     * row, only the preview, which keeps a distance of its own: 6dp less there make the fifth row of cards whole
     * on a TV (it had 265dp of 271; user 2026-12-23). The gap under the last row, empty and part of every row to
     * the grid, then reaches below the section: without that the remote on the fifth row pushed the first one up.
     */
    private void spaceCards() {
        boolean row = isVisible(mBinding.season) || isVisible(mBinding.flag) || isVisible(mBinding.range);
        ViewGroup.MarginLayoutParams section = (ViewGroup.MarginLayoutParams) mBinding.episodeSection.getLayoutParams();
        int top = row ? mCardsTop : mCardsTop - ResUtil.dp2px(6);
        if (section.topMargin == top) return;
        section.topMargin = top;
        mBinding.episodeSection.setLayoutParams(section);
        ViewGroup.MarginLayoutParams grid = (ViewGroup.MarginLayoutParams) mBinding.episode.getLayoutParams();
        grid.bottomMargin = row ? 0 : -ResUtil.dp2px(EpisodeGridView.GAP);
        mBinding.episode.setLayoutParams(grid);
    }

    /**
     * The row of the title's seasons, above the lines (user 2026-12-26). It comes when the source has answered, after the
     * film has started: the cards below make room for it, and the remote stays where it is. Resting on a season opens
     * nothing, since that is another title; OK does.
     */
    @Override
    public void renderSeasons(List<Integer> numbers, int open) {
        boolean shown = !numbers.isEmpty();
        // Asked before the row goes, which takes the remote off it at once.
        if (!shown && mBinding.season.hasFocus()) mBinding.video.requestFocus();
        mSeason = open;
        mSeasonAdapter.setItems(numbers.stream().map(number -> getString(R.string.detail_season, number)).toList(), open, open);
        if (shown && !mBinding.season.hasFocus()) mBinding.season.setSelectedPosition(open);
        if (shown == isVisible(mBinding.season)) return;
        mBinding.season.setVisibility(shown ? View.VISIBLE : View.GONE);
        spaceCards();
        setR2Callback();
        if (shown) mBinding.episode.post(this::keepCardInSight);
    }

    /** The grid is lower now that a row stands above it: the card the remote is on may have been cut off at the bottom. */
    private void keepCardInSight() {
        View card = mBinding.episode.getFocusedChild();
        if (card != null) card.requestRectangleOnScreen(new Rect(0, 0, card.getWidth(), card.getHeight()), true);
    }

    /** From the seasons to the row below them. */
    private boolean leaveSeasons() {
        if (isVisible(mBinding.flag)) return mBinding.flag.requestFocus();
        if (isVisible(mBinding.range)) return mBinding.range.requestFocus();
        if (mEpisodeAdapter.getItemCount() == 0) return false;
        mBinding.episode.focusAfterLayout(mEpisodeAdapter.getPosition());
        return true;
    }

    /** The remote left the row without opening the season it was on: the row goes back to the open one. */
    private void settleSeasonRow() {
        if (!mBinding.season.hasFocus() && isVisible(mBinding.season)) mBinding.season.setSelectedPosition(mSeason);
    }

    @Override
    public boolean linksSeasons() {
        return isShortDrama() || FollowChecker.linksSeasons(getHistoryKey());
    }

    @Override
    public boolean listsFilms() {
        return !isShortDrama();
    }

    @Override
    public void seasonsListed(SeasonTitles.Group group) {
        FollowChecker.seasonsListed(getHistoryKey(), getVodName(), group);
    }

    /** As a title pushed to this page opens, but the film goes first: it is not to be heard while the next one is awaited. */
    @Override
    public void openSeason(String id, String name, String pic) {
        // Back leads to where the first season was opened from, so what the page was opened with stays, but not the episode.
        String from = getHistoryKey();
        Intent intent = new Intent(getIntent());
        intent.putExtra("id", id);
        intent.putExtra("name", name);
        intent.removeExtra("mark");
        putPic(intent, pic);
        saveHistory(true);
        clearPreload();
        stopPlaybackForRefresh();
        openTitle(intent);
        followTitle(from);
        showProgress();
    }

    @Override
    public void showNextSeason(int from, int to) {
        Notify.show(getString(R.string.play_next_season, from, to));
    }

    @Override
    public void awaitSeason(boolean waiting) {
        if (!waiting && !isBuffering() && !mVod.isAddressAwaited()) hideProgress();
        else if (waiting && !isVisible(mBinding.widget.error)) showProgress();
    }

    @Override
    public void renderEpisodes(List<Episode> items) {
        setEpisodeAdapter(items);
    }

    @Override
    public void renderFlagSelection(Flag item) {
        mFlagKeyAt = 0;
        mBinding.flag.setSelectedPosition(mFlagAdapter.indexOf(item));
        notifyItemChanged(mBinding.flag, mFlagAdapter);
    }

    /**
     * Playback moved on: the grid goes to the range of the episode now playing, unless the remote is among the ranges or on
     * another card, where the user is looking at another part of the line. On the playing card it goes along, into the next
     * range as well, and to the same episode of another line, whose places can be others.
     */
    @Override
    public void renderEpisodeSelection(Episode item) {
        boolean elsewhere = isBrowsingEpisodes() || mBinding.range.getFocusedChild() != null;
        int playing = mEpisodeAdapter.getPlayingRange();
        mRangeAdapter.setPlaying(playing);
        if (!elsewhere) showRange(playing);
        mBinding.episode.post(mEpisodeAdapter::refreshSelection);
        if (elsewhere) return;
        if (mBinding.episode.hasRemote()) mBinding.episode.focusAfterLayout(mEpisodeAdapter.getPosition());
        else mBinding.episode.setSelectedPosition(mEpisodeAdapter.getPosition());
    }

    private boolean mBrowsingEpisodes;

    /**
     * Whether the remote is on a card other than the playing one: the user is looking around, and a retry, which says
     * nothing, took the remote back to the playing card (found in review, 2026-12-23). Cards put in anew may not know yet
     * which of them plays: until the remote has reached its place among them, what held before holds.
     */
    private boolean isBrowsingEpisodes() {
        if (!mBinding.episode.isFocusAwaited()) {
            int place = mBinding.episode.getFocusedPosition();
            mBrowsingEpisodes = place != RecyclerView.NO_POSITION && !mEpisodeAdapter.isDrawnPlaying(place);
        }
        return mBrowsingEpisodes && mBinding.episode.hasRemote();
    }

    /**
     * Runs after the detail's synchronous render calls, so it sees the episode the history restored (an
     * already selected episode is never re-rendered as a selection), else the first one. Only while the
     * remote still rests on the preview where renderDetail put it, never in full screen.
     */
    private void focusEpisodeIfPending() {
        mBinding.episode.post(() -> {
            if (!mEpisodeFocusPending || mEpisodeAdapter.getItemCount() == 0) return;
            mEpisodeFocusPending = false;
            if (isFullscreen() || getCurrentFocus() != mBinding.video) return;
            showRange(mEpisodeAdapter.getPlayingRange());
            mBinding.episode.setSelectedPosition(mEpisodeAdapter.getPosition(), true);
        });
    }

    @Override
    public void renderReverseEpisodes(List<Episode> items, boolean scroll) {
        setEpisodeAdapter(items);
        if (scroll) mBinding.episode.setSelectedPosition(mEpisodeAdapter.getPosition());
    }

    @Override
    public int preferredQualityPosition(Result result, int previousPosition) {
        List<String> labels = new ArrayList<>();
        for (com.fongmi.android.tv.bean.Value value : result.getUrl().getValues()) {
            labels.add(value.getV().isEmpty() ? null : value.getN());
        }
        return VodQualityPreference.highest(labels, result.getUrl().getPosition());
    }

    @Override
    public void renderQuality(Result result, boolean visible) {
        // TV resolves the preferred quality before playback; no manual selector.
    }

    @Override
    public void renderQualityVisible(boolean visible) {
    }

    @Override
    public void renderSources(List<Vod> items) {
        mQuickAdapter.submitList(items);
        int visibility = mQuickAdapter.isEmpty() ? View.GONE : View.VISIBLE;
        mBinding.quickSection.setVisibility(visibility);
        mBinding.quick.setVisibility(visibility);
        setR2Callback();
    }

    @Override
    public void renderHistory(History history) {
        mHistory = history;
        updateSkipLabels();
        player().setSpeed(SpeedSetting.getPlayback());
        setScale(getScale());
    }

    @Override
    public void renderUseParse(boolean useParse) {
        setUseParse(useParse);
        mBinding.control.action.parse.setVisibility(isUseParse() ? View.VISIBLE : View.GONE);
        compactMoreGrid();
    }

    @Override
    public void renderArtwork(String url) {
        setArtwork(url);
    }

    @Override
    public void renderDescription(String desc) {
        mBinding.content.setTag(desc);
    }

    @Override
    public void renderPlaybackMetadata(MediaMetadata metadata) {
        if (service() != null && isOwner()) player().setMetadata(metadata);
        mBinding.widget.title.setText(metadata.displayTitle);
        mBinding.widget.title.setSelected(true);
    }

    @Override
    public void onDetailFallbackScheduled() {
        App.post(mR4, 10000);
    }

    @Override
    public void onDetailFallbackCancelled() {
        App.removeCallbacks(mR4);
    }

    @Override
    public void onSearchStarted(String keyword) {
        mQuickAdapter.clear();
        mBinding.quickSection.setVisibility(View.GONE);
        mBinding.quick.setVisibility(View.GONE);
        setR2Callback();
    }

    @Override
    public void onSearchResult() {
        App.removeCallbacks(mR4);
    }

    @Override
    public void showDetailMessage(String msg) {
        Notify.show(msg);
    }

    @Override
    public void showSwitchLine(Flag flag, String reason) {
        Notify.show(VodPlaybackHost.withReason(reason, getString(R.string.play_switch_flag, flag.getFlag())));
    }

    @Override
    public void showSwitchSource(Vod item, String reason) {
        Notify.show(VodPlaybackHost.withReason(reason, getString(R.string.play_switch_site, item.getSiteName())));
    }

    @Override
    public void showNoNext(boolean reversed) {
        Notify.show(reversed ? R.string.error_play_prev : R.string.error_play_next);
    }

    @Override
    public void showNoPrev(boolean reversed) {
        Notify.show(reversed ? R.string.error_play_next : R.string.error_play_prev);
    }

    @Override
    public void finishVod(String reason) {
        finish();
        // After it: the page in front is the one behind this from here on.
        Notify.showBehind(reason);
    }

    private void checkCast() {
        if ((isCast() || isFullStart()) && !isFullscreen()) enterFullscreen();
        else mBinding.progressLayout.showProgress();
    }

    private void checkId() {
        mVod.checkId();
    }

    private void showEmpty() {
        // A full-screen start (history) must not leave a black screen over the empty detail page.
        if (isFullscreen()) exitFullscreen();
        mBinding.progressLayout.showEmpty();
    }

    private void setText(Vod item) {
        String description = android.text.Html.fromHtml(item.getContent(), android.text.Html.FROM_HTML_MODE_LEGACY)
                .toString().replace('\u00A0', ' ').trim();
        mBinding.content.setTag(description);
        String summary = description.replaceAll("[\\s\u3000]+", " ").trim();
        mBinding.summary.setText(summary.isEmpty() ? "暂无内容简介" : getString(R.string.detail_content, summary));
        setText(mBinding.year, R.string.detail_year, item.getYear());
        setText(mBinding.area, R.string.detail_area, item.getArea());
        setText(mBinding.type, R.string.detail_type, item.getTypeName());
        setText(mBinding.director, R.string.detail_director, item.getDirector());
        setText(mBinding.actor, R.string.detail_actor, item.getActor());
    }

    private void setText(TextView view, int resId, String text) {
        if (TextUtils.isEmpty(text) && !TextUtils.isEmpty(view.getText())) return;
        view.setText(Sniffer.buildClickable(resId > 0 ? getString(resId, text) : text, this::clickableSpan), TextView.BufferType.SPANNABLE);
        view.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        view.setLinkTextColor(ResUtil.getColor(R.color.tv_theme_text));
        CustomMovement.bind(view);
    }

    private ClickableSpan clickableSpan(Result result) {
        return new ClickableSpan() {
            @Override
            public void onClick(@NonNull View view) {
                VodActivity.start(getActivity(), getKey(), result);
                setRedirect(true);
            }
        };
    }

    @Override
    public void onItemClick(Flag item) {
        cancelPendingSeek();
        mVod.pickFlag(item);
    }

    /**
     * The line row's selection changed. Following the remote (Left/Right on the row) it is the user picking
     * that line; otherwise it is the row repeating a change the app made, a layout pass late and possibly
     * naming a line that has since moved, and is left alone.
     */
    private void onFlagSelected(Flag item) {
        if (mFlagKeyAt == 0 || android.os.SystemClock.uptimeMillis() - mFlagKeyAt > FLAG_PICK_MS) return;
        cancelPendingSeek();
        mVod.pickFlag(item);
    }

    private void setEpisodeAdapter(List<Episode> items) {
        int visibility = items.isEmpty() ? View.GONE : View.VISIBLE;
        mBinding.episodeSection.setVisibility(visibility);
        mBinding.episode.setVisibility(visibility);
        int columns = EpisodeAdapter.columnsFor(items, episodeGridWidth());
        // The same line shown again (its fresh detail arriving) leaves the remote in the range it is browsing,
        // and on its episode (user 2026-12-23): putting the cards in anew takes it off, and it fell to the preview.
        // Asked before that, afterwards the card has no place.
        int browsing = mBinding.episode.hasRemote() || mBinding.range.getFocusedChild() != null ? mEpisodeAdapter.getRange() : -1;
        isBrowsingEpisodes();
        int place = mBinding.episode.getFocusedPosition();
        Episode focused = mEpisodeAdapter.get(place);
        mEpisodeAdapter.setColumnCount(columns);
        mBinding.episode.setColumnCount(columns);
        mEpisodeAdapter.addAll(items);
        int own = focused == null ? -1 : mEpisodeAdapter.rangeOf(focused);
        if (browsing >= 0) mEpisodeAdapter.showRange(own >= 0 ? own : browsing);
        renderRanges();
        if (focused != null) mBinding.episode.focusAfterLayout(mEpisodeAdapter.placeOf(focused, place));
        setR2Callback();
        focusEpisodeIfPending();
    }

    /** The grid's width; before the first layout, the screen less the page's 38dp margins. */
    private int episodeGridWidth() {
        int width = mBinding.episode.getWidth();
        return width > 0 ? width : ResUtil.getScreenWidth() - ResUtil.dp2px(76);
    }

    private boolean isRevSort() {
        return mHistory != null && mHistory.isRevSort();
    }

    /** The row of ranges of the line on screen: 1-30, 31-60 … Gone when the line fits in one range. */
    private void renderRanges() {
        App.removeCallbacks(mShowRange);
        EpisodeRanges ranges = mEpisodeAdapter.getRanges();
        List<String> labels = new ArrayList<>();
        if (ranges.paged()) for (int i = 0; i < ranges.ranges(); i++) labels.add(ranges.label(i, isRevSort()));
        mRangeAdapter.setItems(labels, mEpisodeAdapter.getRange(), mEpisodeAdapter.getPlayingRange());
        mBinding.range.setVisibility(labels.isEmpty() ? View.GONE : View.VISIBLE);
        if (!labels.isEmpty()) mBinding.range.setSelectedPosition(mEpisodeAdapter.getRange());
        spaceCards();
    }

    /** Puts a range on screen, opened on the playing episode's row when it is in it. */
    private void showRange(int range) {
        if (!mEpisodeAdapter.showRange(range)) return;
        mRangeAdapter.setShown(range);
        mBinding.episode.showRow(mEpisodeAdapter.getPosition());
        if (mBinding.range.getFocusedChild() == null) mBinding.range.setSelectedPosition(range);
    }

    /** The row reports every change of its selection; only one that follows the remote is the user's. */
    private void onRangeFocused(int position) {
        App.removeCallbacks(mShowRange);
        if (!mBinding.range.hasFocus() || position < 0 || position == mEpisodeAdapter.getRange()) return;
        mRangeFocus = position;
        App.post(mShowRange, RANGE_OPEN_MS);
    }

    private void showFocusedRange() {
        if (mBinding.range.hasFocus()) showRange(mRangeFocus);
    }

    /** OK or Down on a range: its cards at once, the remote on the playing one when it is there, else on the first. */
    private boolean enterRange(int range) {
        App.removeCallbacks(mShowRange);
        showRange(range);
        if (mEpisodeAdapter.getItemCount() == 0) return false;
        mBinding.episode.focusAfterLayout(mEpisodeAdapter.getPosition());
        return true;
    }

    /** The remote left the row before a range it passed opened: the row goes back to the range on screen. */
    private void settleRangeRow() {
        if (mBinding.range.hasFocus()) return;
        App.removeCallbacks(mShowRange);
        if (isVisible(mBinding.range)) mBinding.range.setSelectedPosition(mEpisodeAdapter.getRange());
    }

    private void focusPlayingEpisode() {
        showRange(mEpisodeAdapter.getPlayingRange());
        if (mEpisodeAdapter.getItemCount() > 0) mBinding.episode.focusAfterLayout(mEpisodeAdapter.getPosition());
        else mBinding.episode.requestFocus();
    }

    @Override
    public void onItemClick(Episode item) {
        if (shouldEnterFullscreen(item)) return;
        cancelPendingSeek();
        mVod.selectEpisode(item);
        // Picking an episode plays it full screen at once (user 2026-10-25); the first OK used to
        // switch only the preview and a second OK opened full screen.
        if (!isFullscreen()) enterFullscreen();
    }

    private int findFocusDown(int index) {
        List<Integer> orders = Arrays.asList(R.id.season, R.id.flag, R.id.range, R.id.episode, R.id.quick);
        for (int i = 0; i < orders.size(); i++) if (i > index) if (isVisible(findViewById(orders.get(i)))) return orders.get(i);
        return 0;
    }

    private int findFocusUp(int index) {
        List<Integer> orders = Arrays.asList(R.id.season, R.id.flag, R.id.range, R.id.episode, R.id.quick);
        for (int i = orders.size() - 1; i >= 0; i--) if (i < index) if (isVisible(findViewById(orders.get(i)))) return orders.get(i);
        return R.id.video;
    }

    private void updateFocus() {
        int first = findFocusDown(-1);
        for (View view : new View[]{mBinding.video, mBinding.change, mBinding.reverse, mBinding.keep, mBinding.content}) {
            view.setNextFocusDownId(first == 0 ? view.getId() : first);
        }
        mSeasonAdapter.setNextFocusUp(findFocusUp(0));
        mEpisodeAdapter.setNextFocusUp(findFocusUp(3));
        mRangeAdapter.setNextFocusUp(findFocusUp(2));
        mFlagAdapter.setNextFocusUp(findFocusUp(1));
        mFlagAdapter.setNextFocusDown(findFocusDown(1));
        mEpisodeAdapter.setNextFocusDown(findFocusDown(3));
        notifyItemChanged(mBinding.flag, mFlagAdapter);
    }

    private void onRevSort() {
        if (mHistory == null) return;
        mVod.setRevSort(!mHistory.isRevSort());
        mVod.reverseEpisode(false);
    }

    private boolean shouldEnterFullscreen(Episode item) {
        boolean enter = !isFullscreen() && item.isSelected();
        if (enter) openPlaying();
        return enter;
    }

    /**
     * The playing card or the preview pressed: full screen, and when it is the failure of that episode that shows,
     * its address is asked again (user 2026-12-23). Asked with the page already gone: the retry puts the cards in
     * anew, and full screen has noted by then where Back returns to.
     */
    private void openPlaying() {
        enterFullscreen();
        mVod.retryShownFailure();
    }

    private void enterFullscreen() {
        mFocus1 = getCurrentFocus();
        mFocus1Episode = mFocus1 != null && mFocus1.getParent() == mBinding.episode;
        mBinding.detail.setVisibility(View.GONE);
        mBinding.scroll.setVisibility(View.GONE);
        mBinding.video.requestFocus();
        mBinding.video.setForeground(null);
        // Full screen is edge to edge: drop the preview's rounded clip and 1dp border.
        mBinding.video.setClipToOutline(false);
        mBinding.video.setBackgroundColor(Color.BLACK);
        mBinding.video.setLayoutParams(new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        mBinding.flag.setSelectedPosition(mFlagAdapter.getPosition());
        mKeyDown.setFull(true);
        setFullscreen(true);
        updateNetSpeed();
        updateDayTime();
        mFocus2 = null;
    }

    private void exitFullscreen() {
        mBinding.video.setForeground(ResUtil.getDrawable(R.drawable.discovery_focus));
        mBinding.video.setBackgroundResource(R.drawable.detail_preview);
        mBinding.video.setClipToOutline(true);
        mBinding.video.setLayoutParams(mFrameParams);
        mBinding.detail.setVisibility(View.VISIBLE);
        mBinding.scroll.setVisibility(View.VISIBLE);
        restoreFocus1();
        mKeyDown.setFull(false);
        setFullscreen(false);
        updateNetSpeed();
        updateDayTime();
        mFocus2 = null;
        hideInfo();
    }

    private void onContent() {
        if (mBinding.content.getTag() == null) return;
        ContentDialog.create().content(mBinding.content.getTag().toString()).show(this);
    }

    private void onKeep() {
        Keep keep = findKeep();
        // The page still shows the title, but the source in hand has just been said not to open, or may yet turn out so.
        if (keep == null && !mVod.isOpened()) {
            Notify.show(mVod.isUnopened() || isVisible(mBinding.widget.error) ? R.string.keep_unopened : R.string.keep_opening);
            return;
        }
        Notify.show(keep != null ? R.string.keep_del : R.string.keep_add);
        if (keep != null) keep.delete();
        else createKeep();
        checkKeepImg();
    }

    private void onVideo() {
        if (!isFullscreen()) openPlaying();
    }

    private void onChange() {
        cancelPendingSeek();
        mVod.manualSwitchSource();
    }

    private void onRepeat() {
        player().setRepeatOne(!player().isRepeatOne());
        mBinding.control.action.repeat.setSelected(player().isRepeatOne());
    }

    @Override
    public void onRepeatModeChanged(int repeatMode) {
        mBinding.control.action.repeat.setSelected(player().isRepeatOne());
        // An episode that begins again has no end to stop at.
        if (player().isRepeatOne() && mVod.isStopAfter()) setStopAfter(false);
    }

    private void onStopAfter() {
        boolean stop = !mVod.isStopAfter();
        if (stop && player().isRepeatOne()) onRepeat();
        setStopAfter(stop);
    }

    private void setStopAfter(boolean stop) {
        mVod.setStopAfter(stop);
        updateMoreLabels();
    }

    // Where the title was left under another configuration, asked while the page is open on it.
    private androidx.appcompat.app.AlertDialog mElsewhere;

    @Override
    public boolean asksElsewhere() {
        return true;
    }

    @Override
    public void askElsewhere(int number, String episode, long position) {
        if (isFinishing() || isDestroyed()) return;
        // The detail was given again meanwhile: it is the same question.
        if (mElsewhere != null && mElsewhere.isShowing()) return;
        // A date or a name of its own (番外) is said as it is; a film has a time only.
        String time = Util.timeMs(position);
        String name = number > 0 && number < 10000 ? getString(R.string.vod_elsewhere_number, number) : episode.length() > 20 ? episode.substring(0, 20) + "…" : episode;
        mElsewhere = new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setMessage(name.isEmpty() ? getString(R.string.vod_elsewhere_film, time) : getString(R.string.vod_elsewhere, name, time))
                .setPositiveButton(R.string.vod_elsewhere_go_on, (dialog, which) -> mVod.answerElsewhere(true))
                .setNegativeButton(R.string.vod_elsewhere_start, (dialog, which) -> mVod.answerElsewhere(false))
                .setOnCancelListener(dialog -> mVod.leaveElsewhere()).show();
        CloudLoginChooser.markOwn(mElsewhere.getWindow().getDecorView());
        // The remote's next key has to find it, also after a finger opened the title.
        android.widget.Button go = mElsewhere.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
        go.setFocusableInTouchMode(true);
        go.requestFocus();
    }

    @Override
    public void withdrawElsewhere() {
        if (mElsewhere != null) mElsewhere.dismiss();
        mElsewhere = null;
    }

    @Override
    public void onEpisodeStop() {
        // Buffering before its end, the film had kept the screen on. Now the TV may go to sleep.
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateMoreLabels();
        // 更多 may still be open, with OK on the button that turned it on: the next OK plays the episode again.
        if (isFullscreen()) hideControl();
        Notify.show(R.string.vod_stopped_here);
    }

    @Override
    public void renderStopAfter() {
        updateMoreLabels();
    }

    private void checkNext() {
        cancelPendingSeek();
        checkNext(true);
    }

    private void checkNext(boolean notify) {
        mVod.nextEpisode(notify);
    }

    private void checkPrev() {
        cancelPendingSeek();
        mVod.prevEpisode(true);
    }

    private void onNext(boolean notify) {
        Episode item = mEpisodeAdapter.getNext();
        if (!item.isSelected()) onItemClick(item);
        else if (notify) Notify.show(mHistory.isRevPlay() ? R.string.error_play_prev : R.string.error_play_next);
    }

    private void onPrev(boolean notify) {
        Episode item = mEpisodeAdapter.getPrev();
        if (!item.isSelected()) onItemClick(item);
        else if (notify) Notify.show(mHistory.isRevPlay() ? R.string.error_play_next : R.string.error_play_prev);
    }

    private void onScale() {
        int index = getScale();
        String[] array = ResUtil.getStringArray(R.array.select_scale);
        setScale(index == array.length - 1 ? 0 : ++index);
    }

    private void onSpeed() {
        SpeedSettingDialog.create().player(player()).save(true).show(this);
        hideControl();
    }

    private boolean onSpeedLong() {
        SpeedSetting.putPlayback(PlaybackAction.toggleSpeed(player(), mBinding.widget.message));
        return true;
    }

    private void onReset() {
        onRefresh();
    }

    private void onParse() {
        ParseDialog.create().show(this);
        hideControl();
    }

    private void cancelPendingSeek() {
        if (mKeyDown != null) mKeyDown.cancelPendingSeek();
        mSeekBase = -1;
    }

    private void onReplay() {
        cancelPendingSeek();
        mVod.replay();
    }

    private void onRefresh() {
        cancelPendingSeek();
        mVod.refresh();
    }

    // 片头 is set in the first half and 片尾 in the second (PlayerManager.canSetOpening/Ending); the label
    // shows the result, without a notice (user 2026-10-31).
    private void onOpening() {
        long position = player().getPosition();
        long duration = player().getDuration();
        if (mHistory != null && player().canSetOpening(position, duration)) setOpening(position);
    }

    private void onOpeningAdd() {
        if (mHistory == null) return;
        setOpening(Math.max(0, Math.max(0, mHistory.getLineOpening()) + 1000));
    }

    private void onOpeningSub() {
        if (mHistory == null) return;
        setOpening(Math.max(0, Math.max(0, mHistory.getLineOpening()) - 1000));
    }

    private boolean onOpeningReset() {
        setOpening(0);
        return true;
    }

    private void setOpening(long opening) {
        mVod.setOpening(opening);
        updateSkipLabels();
    }

    private void onEnding() {
        long position = player().getPosition();
        long duration = player().getDuration();
        if (mHistory != null && player().canSetEnding(position, duration)) setEnding(duration - position);
    }

    // 片尾 shows where the ending starts, so Up moves that time later (a shorter ending) and Down earlier.
    private void onEndingAdd() {
        if (mHistory == null) return;
        setEnding(Math.max(0, Math.max(0, mHistory.getLineEnding()) - 1000));
    }

    private void onEndingSub() {
        if (mHistory == null) return;
        setEnding(Math.max(0, Math.max(0, mHistory.getLineEnding()) + 1000));
    }

    private boolean onEndingReset() {
        setEnding(0);
        return true;
    }

    private void setEnding(long ending) {
        mVod.setEnding(ending);
        updateSkipLabels();
    }

    /** 片头/片尾 always show their time, 00:00 until one is set (user 2026-10-24). */
    private void updateSkipLabels() {
        if (mHistory == null) return;
        long opening = Math.max(0, mHistory.getLineOpening());
        mBinding.control.action.opening.setText(getString(R.string.vod_opening_time, Util.timeMs(opening)));
        mBinding.control.action.ending.setText(getString(R.string.vod_ending_time, endingText()));
    }

    /**
     * Where the ending starts in this episode (3:00 of a 3:30 one), not its length; the line keeps the
     * length so episodes of other lengths skip the same credits (user 2026-10-31: "last 0:30" was unclear).
     */
    private String endingText() {
        long ending = Math.max(0, mHistory.getLineEnding());
        if (ending == 0) return Util.timeMs(0);
        long playing = service() != null ? player().getDuration() : 0;
        long duration = playing > 0 ? playing : mHistory.getDuration();
        return duration > ending ? Util.timeMs(duration - ending) : "-" + Util.timeMs(ending);
    }

    /** The common strip never needs scrolling: every label change re-fits the controls' side padding. */
    private void setActionStrip() {
        ViewGroup row = (ViewGroup) mBinding.control.action.replay.getParent();
        // For the log: whether a voice assistant presses these by name through accessibility instead of sending keys.
        com.fongmi.android.tv.diagnostics.ExternalControl.services(this);
        View[] watched = new View[row.getChildCount() + 2];
        for (int i = 0; i < row.getChildCount(); i++) watched[i] = row.getChildAt(i);
        watched[row.getChildCount()] = mBinding.control.action.more;
        watched[row.getChildCount() + 1] = mBinding.video;
        com.fongmi.android.tv.diagnostics.ExternalControl.watchClicks(watched);
        row.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (mStripFitPending) return;
            mStripFitPending = true;
            row.post(this::fitActionStrip);
        });
        // The configuration's plugin puts a button of its own (弹幕云搜) beside 重播 every time it returns a
        // play address. It was moved to 更多 only when the controls opened, so one that arrived while they
        // were showing (a failed line being retried, 刷新) stayed in the strip, 14 buttons, until the controls
        // were closed and opened again (user 2026-11-29; reproduced on LDPlayer with 3.6.8). It now leaves
        // the strip as it arrives. Moved a message later: the plugin is still inside its own addView.
        row.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
                if (mStripTidyPending) return;
                mStripTidyPending = true;
                row.post(VideoActivity.this::tidyActionStrip);
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {
            }
        });
    }

    private void tidyActionStrip() {
        mStripTidyPending = false;
        int moved = moveExtensionActionsToMore();
        if (moved == 0) return;
        compactMoreGrid();
        if (mStripTidyLogged) return;
        mStripTidyLogged = true;
        DiagnosticLog.write(App.get(), "plugin_action", "moved=" + moved + " controls=" + (isVisible(mBinding.control.getRoot()) ? "shown" : "hidden"));
    }

    /**
     * Down from the action strip reaches the time bar, and Up from the bar goes back to the control it was
     * left from (user 2026-11-28: the bar could not be picked with the remote). From 2026-10-25 Down went
     * nowhere and only OK-pause landed on the bar. Spatial search finds nothing below 下集, the bar starting
     * right of the position text, so every control names the bar. 片头/片尾 read Up/Down for their values
     * first, so the bar is reached from the other controls.
     */
    private void linkStripToTimeBar() {
        int bar = androidx.media3.ui.R.id.exo_progress;
        ViewGroup row = (ViewGroup) mBinding.control.action.replay.getParent();
        for (int i = 0; i < row.getChildCount(); i++) row.getChildAt(i).setNextFocusDownId(bar);
        mBinding.control.action.more.setNextFocusDownId(bar);
    }

    private boolean isStripControl(View view) {
        return view != null && (view == mBinding.control.action.more || view.getParent() == mBinding.control.action.replay.getParent());
    }

    /** Up from the time bar: the strip control Down left, else 下集 or the first one showing (下集 is hidden on the last episode). */
    private boolean handleTimeBarUp(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_DPAD_UP || event.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (!isVisible(mBinding.control.getRoot()) || getCurrentFocus() != timeBar()) return false;
        View target = isStripControl(mStripFocus) && mStripFocus.isShown() && mStripFocus.isFocusable() ? mStripFocus : stripFocus();
        if (target != timeBar()) target.requestFocus();
        return true;
    }

    // Two presses closer than this are one way along the strip and end where it ends: going back to 下集 quickly, or holding
    // the key on a remote that sends single presses, does not run on to 更多.
    private static final long STRIP_PAUSE_MS = 300;
    private long mStripKeyAt;
    private int mStripKey;

    /** The ends of the strip meet (user 2026-12-28): Left on its first control goes to 更多, twelve presses away, and Right on 更多 back. */
    private boolean handleStripEnds(KeyEvent event) {
        boolean left = KeyUtil.isLeftKey(event), right = KeyUtil.isRightKey(event);
        if (event.getAction() != KeyEvent.ACTION_DOWN || !left && !right || !isVisible(mBinding.control.getRoot())) return false;
        boolean running = event.getRepeatCount() > 0 || event.getKeyCode() == mStripKey && event.getEventTime() - mStripKeyAt < STRIP_PAUSE_MS;
        mStripKeyAt = event.getEventTime();
        mStripKey = event.getKeyCode();
        View more = mBinding.control.action.more, first = stripFocus(), focus = getCurrentFocus();
        if (first == timeBar() || focus != (left ? first : more) || running) return false;
        (left ? more : first).requestFocus();
        focus.playSoundEffect(left ? android.view.SoundEffectConstants.NAVIGATION_LEFT : android.view.SoundEffectConstants.NAVIGATION_RIGHT);
        return true;
    }

    /** Side padding 12dp, shrunk 1dp at a time down to 4dp until the visible controls fit the strip's width. */
    private void fitActionStrip() {
        mStripFitPending = false;
        View strip = mBinding.control.action.toolbar;
        ViewGroup row = (ViewGroup) mBinding.control.action.replay.getParent();
        int available = strip.getWidth() - strip.getPaddingLeft() - strip.getPaddingRight() - row.getPaddingLeft() - row.getPaddingRight();
        if (available <= 0) return;
        int pad = ResUtil.dp2px(12);
        for (int min = ResUtil.dp2px(4); pad > min && stripWidth(row, pad) > available; ) pad -= ResUtil.dp2px(1);
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (child.getPaddingLeft() != pad || child.getPaddingRight() != pad) child.setPadding(pad, child.getPaddingTop(), pad, child.getPaddingBottom());
        }
    }

    private static int stripWidth(ViewGroup row, int pad) {
        int total = 0;
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (child.getVisibility() == View.GONE) continue;
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) child.getLayoutParams();
            int content = child instanceof TextView text ? (int) Math.ceil(text.getPaint().measureText(text.getText().toString())) + 2 * pad : child.getMeasuredWidth();
            total += Math.max(child.getMinimumWidth(), content) + params.leftMargin + params.rightMargin;
        }
        return total;
    }

    private boolean isScreenInfoEnabled() {
        return getSharedPreferences("player_overlay", MODE_PRIVATE).getBoolean("info", true);
    }

    private void updateMoreLabels() {
        moveExtensionActionsToMore();
        mBinding.control.action.render.setText(PlayerSetting.getRender() == 1 ? R.string.vod_render_texture : R.string.vod_render_surface);
        mBinding.control.action.screenInfo.setText(isScreenInfoEnabled() ? R.string.vod_info_on : R.string.vod_info_off);
        mBinding.control.action.netSpeed.setText(isNetSpeedEnabled() ? R.string.vod_speed_on : R.string.vod_speed_off);
        mBinding.control.action.dayTime.setText(isDayTimeEnabled() ? R.string.vod_time_on : R.string.vod_time_off);
        mBinding.control.action.stopAfter.setText(mVod != null && mVod.isStopAfter() ? R.string.vod_stop_on : R.string.vod_stop_off);
        if (service() != null) mBinding.control.action.player.setText(engineName());
        // Of the title of this page: before its film has an address the button said 硬解 with 视频软解 on, and a press took hardware.
        if (service() != null) mBinding.control.action.decode.setText(player().getDecodeText(getPlaybackKey()));
        compactMoreGrid();
    }

    private int moveExtensionActionsToMore() {
        int moved = 0;
        ViewGroup toolbar = (ViewGroup) mBinding.control.action.replay.getParent();
        List<View> common = Arrays.asList(mBinding.control.action.next, mBinding.control.action.prev,
                mBinding.control.action.reset, mBinding.control.action.replay, mBinding.control.action.episodes,
                mBinding.control.action.speed, mBinding.control.action.opening, mBinding.control.action.ending,
                mBinding.control.action.text, mBinding.control.action.danmaku, mBinding.control.action.audio,
                mBinding.control.action.scale);
        // Source plugins may append actions after inflation. Keep their handlers in the overflow menu.
        for (int i = 0; i < toolbar.getChildCount();) {
            View child = toolbar.getChildAt(i);
            if (common.contains(child)) {
                i++;
                continue;
            }
            toolbar.removeView(child);
            if (child.getId() == View.NO_ID) child.setId(View.generateViewId());
            child.setBackgroundResource(R.drawable.player_vod_action);
            child.setAccessibilityDelegate(mPluginPressed);
            // Keep the template in the grid: common actions now use LinearLayout parameters.
            TextView template = mBinding.control.action.player;
            child.setPadding(template.getPaddingLeft(), template.getPaddingTop(), template.getPaddingRight(), template.getPaddingBottom());
            if (child instanceof TextView text) {
                text.setSingleLine(false);
                text.setMaxLines(2);
                text.setGravity(android.view.Gravity.CENTER);
                text.setTextSize(15);
                text.setTextColor(template.getTextColors());
            }
            dropOlderExtension(child);
            mBinding.control.action.moreGrid.addView(child, new android.widget.GridLayout.LayoutParams(
                    (android.widget.GridLayout.LayoutParams) template.getLayoutParams()));
            moved++;
        }
        return moved;
    }

    /** A plugin that makes its button anew for every play would leave one more in 更多 each time: the newest of a name stays. */
    private void dropOlderExtension(View fresh) {
        if (!(fresh instanceof TextView text)) return;
        android.widget.GridLayout grid = mBinding.control.action.moreGrid;
        List<View> own = Arrays.asList(mBinding.control.action.player, mBinding.control.action.decode, mBinding.control.action.render,
                mBinding.control.action.repeat, mBinding.control.action.stopAfter, mBinding.control.action.screenInfo, mBinding.control.action.netSpeed, mBinding.control.action.dayTime, mBinding.control.action.danmakuPick,
                mBinding.control.action.parse, mBinding.control.action.video, mBinding.control.action.edition, mBinding.control.action.chapter);
        for (int i = grid.getChildCount() - 1; i >= 0; i--) {
            View old = grid.getChildAt(i);
            if (own.contains(old) || !(old instanceof TextView other)) continue;
            if (TextUtils.equals(other.getText(), text.getText())) grid.removeViewAt(i);
        }
    }

    private void compactMoreGrid() {
        int visible = 0;
        android.widget.GridLayout grid = mBinding.control.action.moreGrid;
        for (int i = 0; i < grid.getChildCount(); i++) {
            View child = grid.getChildAt(i);
            android.widget.GridLayout.LayoutParams params = (android.widget.GridLayout.LayoutParams) child.getLayoutParams();
            if (child.getVisibility() == View.GONE) {
                params.rowSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED);
                params.columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED);
            } else {
                params.rowSpec = android.widget.GridLayout.spec(visible / 2, android.widget.GridLayout.FILL);
                params.columnSpec = android.widget.GridLayout.spec(visible % 2, android.widget.GridLayout.FILL);
                visible++;
            }
            child.setLayoutParams(params);
        }
    }

    private boolean isNetSpeedEnabled() {
        return getSharedPreferences("player_overlay", MODE_PRIVATE).getBoolean("speed", false);
    }

    /** The live speed shows only in full screen with 网速 on; its own meter so the buffering readout is unaffected. */
    private void updateNetSpeed() {
        boolean show = isFullscreen() && isNetSpeedEnabled() && Traffic.isSupported();
        mBinding.widget.netSpeed.removeCallbacks(mNetSpeedTick);
        mBinding.widget.netSpeed.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        mNetSpeedMeter.reset();
        mBinding.widget.netSpeed.postDelayed(mNetSpeedTick, 1000);
    }

    private void tickNetSpeed() {
        if (!isFullscreen() || !isNetSpeedEnabled()) {
            updateNetSpeed();
            return;
        }
        mBinding.widget.netSpeed.setText(mNetSpeedMeter.read());
        mBinding.widget.netSpeed.postDelayed(mNetSpeedTick, 1000);
    }

    private void updateTopInfo() {
        mBinding.widget.top.setVisibility(isFullscreen() && isVisible(mBinding.control.getRoot()) && isScreenInfoEnabled() ? View.VISIBLE : View.GONE);
        updateDayTime();
    }

    private boolean isDayTimeEnabled() {
        return getSharedPreferences("player_overlay", MODE_PRIVATE).getBoolean("time", false);
    }

    /**
     * The time of day stays on screen in full screen with 时间 on (user 2026-11-29, as 网速 does). The
     * controls' own top line has a clock with seconds in the same corner: while that shows, this one rests.
     */
    private void updateDayTime() {
        boolean show = isFullscreen() && isDayTimeEnabled() && !isVisible(mBinding.widget.top);
        mBinding.widget.dayTime.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) mDayTime.start();
        else mDayTime.stop();
    }

    private void toggleMore() {
        if (isVisible(mBinding.control.action.morePanel)) {
            hideMore();
        } else {
            mBinding.control.action.morePanel.setVisibility(View.VISIBLE);
            updateMoreLabels();
            mBinding.control.action.player.requestFocusFromTouch();
            App.removeCallbacks(mR1);
        }
    }

    private void hideMore() {
        mBinding.control.action.morePanel.setVisibility(View.GONE);
        mBinding.control.action.more.requestFocusFromTouch();
        setR1Callback();
    }

    private boolean isMoreControl(View view) {
        while (view != null) {
            if (view == mBinding.control.action.morePanel) return true;
            view = view.getParent() instanceof View ? (View) view.getParent() : null;
        }
        return false;
    }

    private boolean moveMoreFocus(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN && code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        List<View> visible = new ArrayList<>();
        ViewGroup grid = mBinding.control.action.moreGrid;
        for (int i = 0; i < grid.getChildCount(); i++) {
            View control = grid.getChildAt(i);
            if (control.isShown() && control.isFocusable()) visible.add(control);
        }
        if (visible.isEmpty()) return true;
        int index = visible.indexOf(getCurrentFocus());
        if (index < 0) index = 0;
        int target = index;
        if (code == KeyEvent.KEYCODE_DPAD_UP) target = Math.max(0, index - 2);
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) target = Math.min(visible.size() - 1, index + 2);
        if (code == KeyEvent.KEYCODE_DPAD_LEFT && index % 2 == 1) target--;
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT && index % 2 == 0) target = Math.min(visible.size() - 1, index + 1);
        // The first D-pad event after a touch must leave touch mode before requesting focus.
        visible.get(target).requestFocusFromTouch();
        return true;
    }

    private void onPlayer() {
        PlayerEngineDialog.show(this, mBinding.control.action.player, player());
        hideControl();
    }

    private void onDecode() {
        // The clock keeps going: with the same decoder after all (none other fits an encrypted film) nothing would start it
        // again, and neither the progress nor the way on at the credits came any more.
        player().toggleDecode(getPlaybackKey());
        setPlaybackMode();
    }

    private void onTrack(View view) {
        TrackDialog.create().type(Integer.parseInt(view.getTag().toString())).player(player()).view(mBinding.player.getSubtitleView()).show(this);
        hideControl();
    }

    private void onEdition() {
        EditionDialog.create().player(player()).show(this);
        hideControl();
    }

    private void onChapter() {
        ChapterDialog.create().player(player()).show(this);
        hideControl();
    }

    // A tap turns danmaku on or off (no picker: that is 换弹幕 in 更多). Turning it on fetches the playing episode's danmaku at once.
    private void onDanmaku() {
        boolean on = !isDanmakuOn();
        player().enableDanmaku(on);
        boolean selected = player().getSelectedDanmakuUri() != null;
        DiagnosticLog.write(App.get(), "danmaku_toggle", "on=" + on + " selected=" + selected + " api=" + !DanmakuSetting.getEffectiveApiUrl().isEmpty());
        // A source's danmaku comes through its plugin, which can take half a minute the first time.
        if (on && selected) Notify.show(R.string.danmaku_loading);
        if (on && !selected && mDanmaku.getSpec() != null) {
            Notify.show(R.string.danmaku_searching);
            mDanmaku.searchNow(this::onDanmakuMissing);
        }
        updateDanmakuLabel();
        setR1Callback();
    }

    @Override
    protected void onDanmakuChanged() {
        mDanmaku.checkSwitch();
    }

    /** Another episode's address is on its way: nothing of the one before is left to choose from. */
    public boolean isDanmakuAwaited() {
        return mDanmaku.getSpec() == null && mVod.isAddressAwaited();
    }

    private void onDanmakuMissing() {
        if (isDanmakuOn()) Notify.show(R.string.danmaku_not_found);
    }

    @Override
    protected void onDanmakuLoading() {
        setDanmakuCount(DANMAKU_LOADING);
    }

    @Override
    protected void onDanmakuLoaded(int count) {
        setDanmakuCount(count);
    }

    @Override
    protected void onDanmakuGone(boolean failed) {
        setDanmakuCount(failed ? DANMAKU_FAILED : 0);
        if (!isDanmakuOn()) return;
        if (mDanmaku.isByHand()) {
            // The window says it itself while it is open.
            if (!mDanmaku.isOpen()) Notify.show(R.string.danmaku_pick_gone);
            return;
        }
        Runnable missing = () -> { if (failed && isDanmakuOn()) Notify.show(R.string.danmaku_load_failed); };
        if (!mDanmaku.searchInstead(missing)) missing.run();
    }

    private void setDanmakuCount(int count) {
        mDanmakuCount = count;
        mDanmaku.changed();
    }

    public int getDanmakuCount() {
        return mDanmakuCount;
    }

    public DanmakuSession getDanmaku() {
        return mDanmaku;
    }

    /** 换弹幕: this one, whatever arrives later. */
    public void pickDanmaku(Danmaku item) {
        mDanmaku.pick(item);
        onDanmakuChosen(item.getOrigin());
    }

    /** 换弹幕: automatic again. */
    public void restoreDanmaku() {
        mDanmaku.restore();
        onDanmakuChosen("auto");
    }

    private void onDanmakuChosen(String kind) {
        // Choosing one says that danmaku is wanted.
        if (!isDanmakuOn() && service() != null) player().enableDanmaku(true);
        updateDanmakuLabel();
        mDanmaku.changed();
        DiagnosticLog.write(App.get(), "danmaku_choice", "kind=" + kind + " results=" + mDanmaku.getResults().size());
    }

    public boolean isDanmakuOn() {
        return DanmakuSetting.isLoad() && DanmakuSetting.isShow();
    }

    private void updateDanmakuLabel() {
        boolean on = isDanmakuOn();
        mBinding.control.action.danmaku.setText(on ? R.string.danmaku_state_on : R.string.danmaku_state_off);
        mBinding.control.action.danmaku.setActivated(on);
    }

    private void onToggle() {
        if (isVisible(mBinding.control.getRoot())) hideControl();
        else showControl(getFocus2());
    }

    private void showProgress() {
        // Playing backwards seeks every tick; its own bubble already shows where it is.
        if (mRewindPosition >= 0) return;
        mBinding.progress.getRoot().setVisibility(View.VISIBLE);
        App.post(mR3, 0);
        hideCenter();
        hideError();
    }

    private void hideProgress() {
        mBinding.progress.getRoot().setVisibility(View.GONE);
        App.removeCallbacks(mR3);
        Traffic.reset();
    }

    private void showError(String text) {
        PlaybackAction.hideSpeedHint(mBinding.widget.message);
        errorLook(false, text.length());
        // The bubble of a seek lies over this text, and nothing took it away any more once the film was given up.
        hideCenter();
        mBinding.widget.error.setVisibility(View.VISIBLE);
        mBinding.widget.text.setText(text);
        hideProgress();
    }

    /** A line refused for want of a drive login: which drive stands out, where to scan has a line of its own. */
    private void showLogin(com.fongmi.android.tv.cloudlogin.DriveLogins.Notice notice) {
        if (notice.headline().isEmpty()) {
            showError(notice.text());
            return;
        }
        PlaybackAction.hideSpeedHint(mBinding.widget.message);
        errorLook(true, notice.headline().length());
        hideCenter();
        mBinding.widget.error.setVisibility(View.VISIBLE);
        mBinding.widget.text.setText(notice.headline());
        part(mBinding.widget.loginSaid, notice.said());
        part(mBinding.widget.loginPath, notice.way().path().isEmpty() ? "" : notice.way().path() + "  " + notice.way().verb());
        part(mBinding.widget.loginNote, notice.notes());
        // The preview has no room for the picture as well: the last line, that the app stays on the line picked, was pushed out.
        if (!notice.note().isEmpty()) mBinding.widget.errorIcon.setVisibility(View.GONE);
        hideProgress();
    }

    private void part(android.widget.TextView view, String text) {
        view.setText(text);
        view.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** The error box as it always was, or with the login design's icon and headline. */
    private void errorLook(boolean login, int length) {
        mBinding.widget.errorIcon.setVisibility(View.VISIBLE);
        mBinding.widget.errorIcon.setImageResource(login ? R.drawable.ic_drive_login : R.drawable.ic_widget_error);
        // One drive's name fits large; two or more are set smaller so the line stays whole in the preview.
        mBinding.widget.text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, !login ? 16 : length > 11 ? 19 : 24);
        mBinding.widget.text.setTypeface(login ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
        if (login) return;
        part(mBinding.widget.loginSaid, "");
        part(mBinding.widget.loginPath, "");
        part(mBinding.widget.loginNote, "");
    }

    private void hideError() {
        mBinding.widget.error.setVisibility(View.GONE);
        mBinding.widget.text.setText("");
    }

    private void showInfo() {
        updateTopInfo();
        // Playing backwards pauses the video; its own bubble already shows the time.
        if (mRewindPosition >= 0) return;
        mBinding.widget.action.setImageResource(R.drawable.ic_vod_resume);
        mBinding.widget.center.setVisibility(View.VISIBLE);
        mBinding.widget.duration.setText(player().getDurationTime());
        mBinding.widget.position.setText(player().getPositionTime(0));
    }

    private void hideInfo() {
        mBinding.widget.top.setVisibility(View.GONE);
        mBinding.widget.center.setVisibility(View.GONE);
        updateDayTime();
    }

    private void showControl(View view) {
        updateMoreLabels();
        updateSkipLabels(); // the line may have changed since the times were last shown
        mBinding.control.getRoot().setVisibility(View.VISIBLE);
        if (service() != null) mBinding.control.action.speed.setText(SpeedSetting.format(player().getSpeed()));
        updateTopInfo();
        view.requestFocusFromTouch();
        setR1Callback();
    }

    private void hideControl() {
        mBinding.control.action.morePanel.setVisibility(View.GONE);
        mBinding.control.getRoot().setVisibility(View.GONE);
        updateTopInfo();
        App.removeCallbacks(mR1);
    }

    private void hideCenter() {
        mBinding.widget.action.setImageResource(R.drawable.ic_vod_resume);
        mBinding.widget.center.setVisibility(View.GONE);
        updateTopInfo();
    }

    /**
     * A seek's bubble goes, and the spinner it stood in for comes back while there is still something to wait for:
     * no event does that (the player was loading before the seek and is loading after it), and a retry has no other
     * sign (user 2026-12-23). A failure on screen stays.
     */
    private void hideSeek() {
        hideCenter();
        if (!isVisible(mBinding.widget.error) && (mVod.isAddressAwaited() || isBuffering())) showProgress();
    }

    private void setTraffic() {
        Traffic.setSpeed(mBinding.progress.traffic);
        App.post(mR3, 1000);
    }

    private void setR1Callback() {
        if (isScrubbing() || isVisible(mBinding.control.action.morePanel)) return;
        // Paused controls stay up (with Up/Down on the volume they are the remote's way back in), but not
        // for good: a pause left for hours must not burn the control bar into an OLED screen.
        boolean paused = controller() != null && !controller().getPlayWhenReady();
        App.post(mR1, paused ? PAUSED_HIDE_MS : Constant.INTERVAL_HIDE);
    }

    @Override
    protected void onScrubbingChanged(boolean scrubbing) {
        if (scrubbing) {
            cancelPendingSeek();
            hideSeek();
            App.removeCallbacks(mR1);
        }
        else if (isVisible(mBinding.control.getRoot())) setR1Callback();
    }

    private void setR2Callback() {
        App.post(mR2, 500);
    }

    private void setArtwork(String url) {
        mHistory.setVodPic(url);
        setArtwork();
    }

    private void setArtwork() {
        ImgUtil.load(this, mHistory.getVodPic(), new CustomTarget<>() {
            @Override
            public void onResourceReady(@NonNull Drawable resource, @Nullable Transition<? super Drawable> transition) {
                mBinding.player.setDefaultArtwork(resource);
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                mBinding.player.setDefaultArtwork(errorDrawable);
            }
        });
    }

    private void saveHistory(boolean exit) {
        PlaybackService service = service();
        // Without an address, as after a web page that gave none, the player still has the place of the film before.
        boolean owner = service != null && getPlaybackKey().equals(service.player().getKey()) && !service.player().isEmpty();
        long position = owner ? service.player().getPosition() : C.TIME_UNSET;
        long duration = owner ? service.player().getDuration() : C.TIME_UNSET;
        if (mVod != null) mVod.saveHistory(exit, System.currentTimeMillis(), position, duration);
    }

    private void checkKeepImg() {
        boolean kept = findKeep() != null;
        mBinding.keep.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0);
        mBinding.keep.setText(kept ? R.string.detail_remove_keep : R.string.detail_add_keep);
    }

    private void createKeep() {
        Keep keep = new Keep();
        keep.setKey(getHistoryKey());
        keep.setCid(getConfigId());
        keep.setVodPic(mHistory.getVodPic());
        keep.setVodName(getVodName());
        keep.setSiteName(getSite().getName());
        keep.setCreateTime(System.currentTimeMillis());
        keep.save();
    }

    private void updateKeep() {
        Keep keep = findKeep();
        if (keep != null) {
            keep.setVodName(mHistory.getVodName());
            keep.setVodPic(mHistory.getVodPic());
            keep.save();
        }
    }

    private final PlaybackService.NavigationCallback mNavigationCallback = new PlaybackService.NavigationCallback() {
        @Override
        public String kind() {
            return "vod";
        }

        @Override
        public void onNext() {
            checkNext();
        }

        @Override
        public void onPrev() {
            checkPrev();
        }

        @Override
        public void onStop() {
            finish();
        }

        @Override
        public void onReplay() {
            VideoActivity.this.onReplay();
        }
    };

    @Override
    protected String getPlaybackKey() {
        return getHistoryKey();
    }

    @Override
    protected void onPrepare() {
        // A prepare can be triggered asynchronously by the playback service
        // after the user has released a directional seek key. Drop that
        // stale callback before the new player state is applied.
        cancelPendingSeek();
        setPlaybackMode();
    }

    @Override
    protected void onDecodeChanged() {
        setPlaybackMode();
    }

    @Override
    protected void onTracksChanged() {
        setTrackVisible();
    }

    @Override
    protected void onMediaOptionsChanged() {
        setMediaOptionVisible();
    }

    @Override
    protected void onError(String msg) {
        cancelPendingSeek();
        // Here already: a failure that waits for the source's detail is dealt with only when that has come.
        dropHold();
        mVod.playbackError(msg, player().takeSourceRefused(), player().takeAddressRefused());
    }

    @Override
    protected void onReclaim() {
        cancelPendingSeek();
        mVod.refresh();
    }

    @Override
    protected void onStateChanged(int state) {
        switch (state) {
            case Player.STATE_BUFFERING:
                showProgress();
                mClock.setCallback(null);
                break;
            case Player.STATE_READY:
                mVod.playbackReady();
                hideProgress();
                player().reset();
                mClock.setCallback(this);
                break;
            case Player.STATE_ENDED:
                // If there is no next episode, the delayed seek callback must
                // not apply to the ended item after playback transitions.
                cancelPendingSeek();
                hideProgress();
                mVod.playbackEnded();
                mClock.setCallback(null);
                break;
        }
    }

    @Override
    protected void onPlayingChanged(boolean isPlaying) {
        if (isPlaying) {
            hideCenter();
        } else if (isPaused()) {
            if (isFullscreen()) showInfo();
            else hideInfo();
        }
    }

    @Override
    protected void onSizeChanged(VideoSize size) {
        mBinding.widget.size.setText(player().getSizeText());
    }

    @Override
    public void onTimeChanged(long time) {
        if (!isOwner() || !player().isVod()) return;
        long position = player().getPosition();
        long duration = player().getDuration();
        if (position < 0 || duration <= 0) return;
        mVod.onTimeChanged(time, position, duration);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (isRedirect()) return;
        if (event.getType() == RefreshEvent.Type.DETAIL) {
            cancelPendingSeek();
            mVod.refreshDetail();
        } else if (event.getType() == RefreshEvent.Type.PLAYER) {
            cancelPendingSeek();
            mVod.refresh();
        } else if (event.getType() == RefreshEvent.Type.VOD) {
            cancelPendingSeek();
            mVod.updateVod(event.getVod());
        }
        else if (event.getType() == RefreshEvent.Type.SUBTITLE) player().setSub(Sub.from(event.getPath()));
        else if (event.getType() == RefreshEvent.Type.DANMAKU) onDanmakuPushed(event.getPath());
    }

    /**
     * A plugin hands over a danmaku (its own search window, 弹幕云搜). It says nothing of the episode it is
     * for and goes on whatever plays now, so the log keeps how long this episode had been open: one that
     * lands right after a change of episode was asked for the episode before. Some plugins push one at every episode
     * by themselves, soon or, on a slow line, late: only the user turning to the plugin meanwhile makes it their choice.
     * One the user picked in 换弹幕 stays.
     */
    private void onDanmakuPushed(String path) {
        long age = mDanmakuAt == 0 ? -1 : android.os.SystemClock.elapsedRealtime() - mDanmakuAt;
        boolean playing = playSpec() != null;
        boolean shown = playing && mDanmaku.push(Danmaku.from(path).origin(Danmaku.PUSH), mPluginAsked);
        DiagnosticLog.write(App.get(), "danmaku_push", "age=" + age + "ms by=" + (mPluginAsked ? "user" : "plugin") + " shown=" + shown);
        // Asked for in the plugin's own window, it would otherwise seem to have done nothing.
        if (mPluginAsked && playing && !shown && mDanmaku.isByHand()) Notify.show(R.string.danmaku_pick_pushed);
    }

    @Override
    protected long startPositionMs() {
        return mVod == null ? C.TIME_UNSET : mVod.startPositionMs();
    }

    private void setTrackVisible() {
        PlaybackAction.setTracks(player(), mBinding.control.action.text, mBinding.control.action.audio, mBinding.control.action.video);
        compactMoreGrid();
    }

    private void setMediaOptionVisible() {
        PlaybackAction.setMediaOptions(player(), mBinding.control.action.edition, mBinding.control.action.chapter);
        compactMoreGrid();
    }

    @Override
    public void onItemClick(Vod item) {
        cancelPendingSeek();
        mVod.selectSource(item);
    }

    @Override
    public void onParse(Parse item) {
        cancelPendingSeek();
        mVod.selectParse(item);
    }

    private void onPaused() {
        controller().pause();
    }

    private void onPlay() {
        if (mHistory != null && isEnded()) controller().seekTo(mHistory.getLineOpening());
        if (!player().isEmpty() && isIdle()) controller().prepare();
        controller().play();
    }

    private boolean isFullscreen() {
        return fullscreen;
    }

    private void setFullscreen(boolean fullscreen) {
        this.fullscreen = fullscreen;
    }

    public boolean isUseParse() {
        return useParse;
    }

    public void setUseParse(boolean useParse) {
        this.useParse = useParse;
    }

    private View getFocus1() {
        // Shown, not only visible itself: the row it was in may have gone meanwhile (the lines, once one is left).
        return mFocus1 == null || !mFocus1.isShown() ? mBinding.video : mFocus1;
    }

    /**
     * Back from full screen returns to the episode playing now: the remembered card is the one picked before
     * full screen, which is stale once playback moved on to the next episode (user 2026-10-30: 22 stayed
     * focused after 23 played).
     */
    private void restoreFocus1() {
        View focus = getFocus1();
        if ((mFocus1Episode || focus.getParent() == mBinding.episode) && mEpisodeAdapter.getItemCount() > 0) focusPlayingEpisode();
        else focus.requestFocus();
    }

    private View getFocus2() {
        if (isMoreControl(mFocus2)) return mBinding.control.action.more;
        // The time bar is the default stop: a stray OK there pauses instead of skipping to the next episode.
        return !isControlFocus(mFocus2) || mFocus2.getVisibility() != View.VISIBLE || mFocus2 == mBinding.control.action.opening || mFocus2 == mBinding.control.action.ending ? timeBar() : mFocus2;
    }

    private View timeBar() {
        return mBinding.control.seek.findViewById(androidx.media3.ui.R.id.exo_progress);
    }

    /** OK on the time bar toggles playback; a press that commits a scrub stays the time bar's own. */
    private boolean handleTimeBarCenter(KeyEvent event) {
        if (!KeyUtil.isEnterKey(event) || !isVisible(mBinding.control.getRoot()) || getCurrentFocus() != timeBar()) {
            mTimeBarCenter = false;
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) mTimeBarCenter = !isScrubbing();
            return mTimeBarCenter;
        }
        if (event.getAction() != KeyEvent.ACTION_UP || !mTimeBarCenter) return false;
        mTimeBarCenter = false;
        onKeyCenter();
        return true;
    }

    private boolean isControlFocus(View view) {
        if (view == null || !view.isFocusable()) return false;
        View root = mBinding.control.getRoot();
        for (android.view.ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
            if (parent == root) return true;
        }
        return false;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        com.fongmi.android.tv.diagnostics.ExternalControl.key(this, event);
        if (isVisible(mBinding.control.action.morePanel) && moveMoreFocus(event)) return true;
        if (isFullscreen() && KeyUtil.isMenuKey(event)) onToggle();
        if (isVisible(mBinding.control.getRoot())) setR1Callback();
        if (handleMediaEpisodeKey(event)) return true;
        if (handleTimeBarCenter(event)) return true;
        if (event.getAction() == KeyEvent.ACTION_DOWN && (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event)) && !isFullscreen() && mBinding.flag.hasFocus()) mFlagKeyAt = android.os.SystemClock.uptimeMillis();
        if (isVisible(mBinding.control.getRoot()) && isStripControl(getCurrentFocus())) mStripFocus = getCurrentFocus();
        if (handleTimeBarUp(event)) return true;
        if (handleStripEnds(event)) return true;
        int code = event.getKeyCode();
        boolean direction = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (isFullscreen() && isVisible(mBinding.control.getRoot()) && event.getAction() == KeyEvent.ACTION_DOWN && direction && !isControlFocus(getCurrentFocus()) && !isScrubbing()) {
            View target = getFocus2();
            if (target.requestFocusFromTouch()) {
                mFocus2 = target;
                return true;
            }
        }
        if (isVisible(mBinding.control.getRoot()) && isControlFocus(getCurrentFocus())) mFocus2 = getCurrentFocus();
        if (isFullscreen() && isGone(mBinding.control.getRoot()) && mKeyDown.hasEvent(event) && service() != null) return mKeyDown.onKeyDown(event);
        if (handleMediaSeekKey(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    private boolean handleMediaEpisodeKey(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_MEDIA_PREVIOUS && code != KeyEvent.KEYCODE_MEDIA_NEXT) return false;
        // Consume both edges. Letting ACTION_DOWN reach MediaSession while
        // handling ACTION_UP here executes the same key twice on some TV
        // firmwares.
        if (event.getAction() == KeyEvent.ACTION_UP) {
            if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) checkPrev();
            else checkNext();
        }
        return true;
    }

    private boolean handleMediaSeekKey(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_MEDIA_FAST_FORWARD && code != KeyEvent.KEYCODE_MEDIA_REWIND) return false;
        if (controller() == null || !hasPlaybackSource() || isScrubbing()) return true;
        // Consume the press edge so the service MediaSession cannot perform a
        // second seek; apply the one user action on release.
        if (event.getAction() == KeyEvent.ACTION_UP) {
            long intervalMs = mediaSeekInterval(event);
            mKeyDown.onMediaSeek(code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ? intervalMs : -intervalMs);
        }
        return true;
    }

    private long mediaSeekInterval(KeyEvent event) {
        return MediaSeekPolicy.intervalMs(event.getEventTime() - event.getDownTime(), event.getRepeatCount());
    }

    /**
     * Steps count from where playback was at the first press, so the bubble moves exactly one step per
     * press and the seek lands on the time it showed; counted from the moving position the shown time
     * crept ahead by the seconds played meanwhile (user 2026-10-24: the time looked odd).
     */
    @Override
    public void onSeeking(long time) {
        // Nothing to seek in while the address is awaited: the spinner stays and the press does not count.
        if (!hasPlaybackSource()) {
            mKeyDown.reset();
            return;
        }
        if (mSeekBase < 0) mSeekBase = player().getPosition();
        mBinding.widget.center.setVisibility(View.VISIBLE);
        mBinding.widget.duration.setText(player().getDurationTime());
        mBinding.widget.position.setText(Util.timeMs(Math.clamp(mSeekBase + time, 0, Math.max(0, player().getDuration()))));
        mBinding.widget.action.setImageResource(time > 0 ? R.drawable.ic_widget_forward : R.drawable.ic_widget_rewind);
        hideProgress();
    }

    @Override
    public void onSeekEnd(long time) {
        if (mSeekBase >= 0 && time != 0) time = mSeekBase + time - player().getPosition();
        mSeekBase = -1;
        if (time == 0 || controller() == null || !hasPlaybackSource() || isScrubbing()) {
            mKeyDown.reset();
            hideSeek();
            return;
        }
        // While a failure shows or waits for the source's detail the film does not move, and nothing else would take the
        // bubble away.
        if (seekTo(time) || isBuffering() || mVod.isAddressAwaited() || isVisible(mBinding.widget.error)) hideSeek();
        mKeyDown.reset();
    }

    @Override
    public void onSpeedUp() {
        if (!player().isPlaying()) return;
        PlaybackAction.startSpeedPress(player(), mBinding.widget.message);
    }

    @Override
    public void onSpeedEnd() {
        PlaybackAction.hideSpeedHint(mBinding.widget.message);
        player().setSpeed(SpeedSetting.getPlayback());
    }

    // Playing backwards: the video is paused and the shown time moves back at the long-press speed in real
    // time; the picture follows with exact seeks, a new one only once the last has drawn (seeks sent on a
    // fixed tick were each cancelled by the next before they drew, and key-frame seeks barely moved the
    // picture on streams with long key-frame gaps).
    private static final long REWIND_TICK_MS = 100;
    private final Runnable rewindTick = this::rewindTick;
    private long mRewindPosition = -1;
    private long mRewindFrom, mRewindStart, mRewindSeek;
    private boolean mRewindResume;

    /** A finger held on the left third plays backwards at the long-press speed until it lifts. */
    @Override
    public void onRewindStart() {
        if (controller() == null || !hasPlaybackSource() || player().isEmpty()) return;
        mRewindResume = controller().getPlayWhenReady();
        mRewindPosition = mRewindFrom = mRewindSeek = player().getPosition();
        mRewindStart = android.os.SystemClock.uptimeMillis();
        hideCenter();
        controller().pause();
        rewindTick();
    }

    private void rewindTick() {
        if (controller() == null) return;
        float speed = SpeedSetting.getLongPress();
        mRewindPosition = Math.max(0, mRewindFrom - (long) ((android.os.SystemClock.uptimeMillis() - mRewindStart) * speed));
        if (player().getPlaybackState() != androidx.media3.common.Player.STATE_BUFFERING && mRewindSeek - mRewindPosition >= REWIND_TICK_MS) {
            mRewindSeek = mRewindPosition;
            player().seekTo(mRewindPosition);
        }
        hideProgress();
        showHoldTime(R.drawable.ic_widget_rewind, mRewindPosition);
        if (mRewindPosition > 0) App.post(rewindTick, REWIND_TICK_MS);
    }

    @Override
    public void onRewindEnd() {
        App.removeCallbacks(rewindTick);
        if (mRewindPosition < 0) return;
        // Land where the hint says, also when the last seek was skipped while one was still drawing.
        if (mRewindSeek != mRewindPosition) player().seekTo(mRewindPosition);
        mRewindPosition = -1;
        hideSeek();
        if (mRewindResume && controller() != null) controller().play();
    }

    /**
     * The film under the finger is gone, asked again or given up: the hold ends before the finger lifts. A rewind
     * kept the spinner off, a retry's only sign (user 2026-12-23), and lifting the finger played the film on:
     * after a failure that started the same address once more, in place of the text just shown. A film asked
     * again starts by itself. A hold forward went on drawing its bubble over the text.
     */
    private void dropHold() {
        onForwardEnd();
        if (mRewindPosition < 0) return;
        App.removeCallbacks(rewindTick);
        mRewindPosition = -1;
        hideCenter();
    }

    // A finger held on the right third plays at 2x (user 2026-11-20; it was 5x from 2026-11-03); the bubble
    // shows the time playing rather than 倍速 (user 2026-11-02). The remote's long-press Up keeps its speed and hint.
    private static final float HOLD_FORWARD_SPEED = 2f;
    private static final long FORWARD_TICK_MS = 200;
    private final Runnable forwardTick = this::forwardTick;
    private boolean mForwarding;

    @Override
    public void onForwardStart() {
        if (!player().isPlaying()) return;
        player().setSpeed(HOLD_FORWARD_SPEED);
        mForwarding = true;
        forwardTick();
    }

    private void forwardTick() {
        showHoldTime(R.drawable.ic_widget_forward, player().getPosition());
        App.post(forwardTick, FORWARD_TICK_MS);
    }

    @Override
    public void onForwardEnd() {
        App.removeCallbacks(forwardTick);
        if (!mForwarding) return;
        mForwarding = false;
        player().setSpeed(SpeedSetting.getPlayback());
        hideCenter();
    }

    /** The centre bubble during a hold: direction and the time on screen. */
    private void showHoldTime(int icon, long position) {
        mBinding.widget.center.setVisibility(View.VISIBLE);
        mBinding.widget.action.setImageResource(icon);
        mBinding.widget.duration.setText(player().getDurationTime());
        mBinding.widget.position.setText(Util.timeMs(Math.max(0, position)));
    }

    // With the controls hidden Up/Down open them, playback continuing (user 2026-10-24: volume belongs to the
    // TV remote; touch screens have no swipe volume either, user 2026-11-02). They land on 下集 in the action
    // strip, not on the time bar (user 2026-10-25: Left/Right already seek while the bar is hidden); without
    // a next episode, on the first visible strip control. OK-pause still opens on the time bar, whose OK plays.
    @Override
    public void onKeyUp() {
        showControl(stripFocus());
    }

    @Override
    public void onKeyDown() {
        showControl(stripFocus());
    }

    private View stripFocus() {
        View next = mBinding.control.action.next;
        if (next.getVisibility() == View.VISIBLE && next.isEnabled()) return next;
        ViewGroup row = (ViewGroup) mBinding.control.action.replay.getParent();
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (child.getVisibility() == View.VISIBLE && child.isFocusable()) return child;
        }
        return timeBar();
    }

    @Override
    public void onLongSeekStep(long stepMs) {
        Notify.show("快进快退步长已调为 " + stepMs / 1000 + " 秒");
    }

    @Override
    public void onKeyCenter() {
        if (controller() == null || service() == null) return;
        // Commit the coalesced directional seek before toggling playback. A
        // delayed callback must not resume a pause requested by this key.
        mKeyDown.commitPendingSeek();
        // Over, it counts as playing still: the first press paused that and only the second one played it again.
        if (controller().getPlayWhenReady() && !isEnded()) {
            // Pausing shows the controls, so remotes without a Menu key can still reach them.
            onPaused();
            showControl(timeBar());
            return;
        }
        if (player().isEmpty()) onRefresh();
        else onPlay();
        hideControl();
    }

    @Override
    public void onSingleTap() {
        if (isFullscreen()) onToggle();
    }

    @Override
    public void onDoubleTap() {
        if (isFullscreen()) onKeyCenter();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode == RESULT_OK && requestCode == 1001) PlaybackIntent.onExternalResult(data, service()::dispatchNext, controller()::seekTo);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus && isPluginWindowOver()) mPluginAsked = true;
    }

    /** A window of the source's plugin lies over this page: a dialog that none of the app's own fragments shows. */
    private boolean isPluginWindowOver() {
        List<View> own = new ArrayList<>();
        addDialogs(getSupportFragmentManager(), own);
        if (mElsewhere != null && mElsewhere.isShowing()) own.add(mElsewhere.getWindow().getDecorView());
        // Before Android 10 there is no list of windows: the page is in front, and something not the app's has the keys.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return own.isEmpty() && getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED);
        for (View root : WindowInspector.getGlobalWindowViews()) if (!own.contains(root) && CloudLoginChooser.isSourceDialog(root)) return true;
        return false;
    }

    private static void addDialogs(FragmentManager manager, List<View> views) {
        for (Fragment item : manager.getFragments()) {
            Dialog dialog = item instanceof DialogFragment sheet ? sheet.getDialog() : null;
            if (dialog != null && dialog.getWindow() != null) views.add(dialog.getWindow().getDecorView());
            if (item.isAdded()) addDialogs(item.getChildFragmentManager(), views);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        mClock.stop().start();
        updateNetSpeed();
        updateDayTime();
    }

    @Override
    protected void onPause() {
        // Home/another activity can animate for longer than the seek debounce
        // before onStop. Revoke queued input as soon as this screen loses focus.
        cancelPendingSeek();
        hideSeek();
        onRewindEnd();
        onForwardEnd();
        super.onPause();
    }

    @Override
    protected void onStop() {
        // The activity may stop without being destroyed (home/PiP/another
        // surface). Do not let a queued key seek mutate a hidden player.
        cancelPendingSeek();
        mBinding.widget.netSpeed.removeCallbacks(mNetSpeedTick);
        mDayTime.stop();
        super.onStop();
        saveHistory(false);
        if (PlayerSetting.isBackgroundOff()) mClock.stop();
    }

    /** Android keeps the intent the page was opened with: made anew after its process was ended, it was back on the first season. */
    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (getIntent().getBooleanExtra(SEASON, false)) outState.putParcelable(SEASON, getIntent());
    }

    @Override
    protected void onBackInvoked() {
        cancelPendingSeek();
        if (isVisible(mBinding.control.action.morePanel)) {
            hideMore();
        } else if (isVisible(mBinding.control.getRoot())) {
            hideControl();
            // Paused, the bar is up because of the pause rather than to be used: one Back leaves
            // full screen (user 2026-10-24: it took two presses).
            if (isFullscreen() && controller() != null && !controller().getPlayWhenReady()) exitFullscreen();
        } else if (isVisible(mBinding.widget.center)) {
            hideSeek();
        } else if (isFullscreen()) {
            exitFullscreen();
        } else {
            mViewModel.stopSearch();
            if (isTaskRoot()) startActivity(new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            super.onBackInvoked();
        }
    }

    @Override
    protected void onDestroy() {
        withdrawElsewhere();
        mVod.release();
        cancelPendingSeek();
        mClock.release();
        mDayTime.release();
        saveHistory(true);
        mDanmaku.release();
        RefreshEvent.keep();
        App.removeCallbacks(mR1, mR2, mR3, mR4);
        super.onDestroy();
    }
}
