package com.fongmi.android.tv.ui.activity;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.drm.FrameworkMediaDrm;
import androidx.media3.mpvplayer.MpvPlayer;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.media3.ui.PlayerSeekView;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.TimeBar;
import androidx.media3.ui.danmaku.DanmakuConfig;
import androidx.media3.ui.danmaku.DanmakuController;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.playback.PlaybackIntent;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.media.PlaySpec;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.SubtitleSetting;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.utils.ResUtil;
import com.github.catvod.net.NetTrace;
import com.github.catvod.net.OkHttp;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public abstract class PlaybackActivity extends BaseActivity implements MediaController.Listener, Player.Listener, ServiceConnection {

    private final List<ServiceReadyObserver<?>> serviceReadyObservers = new ArrayList<>();
    private final List<Runnable> foreverObserverRemovers = new ArrayList<>();
    // A source plugin can pass the 30s read timeout preparing its danmaku, then answers at once.
    private static final int DANMAKU_RETRIES = 2;
    private static final long DANMAKU_RETRY_MS = 2_000;
    private static final long DANMAKU_LOAD_MS = 60_000;
    private final Runnable mDanmakuRetry = this::syncDanmakuSource;
    private final Runnable mDanmakuExpired = this::onDanmakuExpired;
    private int mDanmakuRetries;
    // The play whose danmaku was handed to the view. Its load can end after the player has gone on to another address,
    // about which it says nothing, even when both have the same danmaku address.
    private PlaySpec mDanmakuSpec;
    // How many comments the view has loaded, -1 until it has.
    private int mDanmakuLoaded = -1;
    private ListenableFuture<MediaController> mControllerFuture;
    private MediaController mController;
    private PlaybackService mService;
    private boolean initialized;
    private boolean audioOnly;
    private boolean scrubbing;
    private boolean redirect;
    private boolean bound;
    private boolean serviceStarted;
    private boolean stop;
    private boolean lock;
    private boolean wasPlayingBeforeScrub;

    protected MediaController controller() {
        return mController;
    }

    protected PlaybackService service() {
        return mService;
    }

    protected PlayerManager player() {
        return mService.player();
    }

    /** What this page plays; null while the player holds nothing, or another page's film. */
    @Nullable
    protected PlaySpec playSpec() {
        return mService != null && isOwner() ? player().getPlaySpec() : null;
    }

    protected boolean isRedirect() {
        return redirect;
    }

    protected void setRedirect(boolean redirect) {
        this.redirect = redirect;
        if (mService != null) mService.setNavigationCallback(redirect ? null : getNavigationCallback(), getPlaybackKey());
    }

    protected void updateNavigationKey() {
        updateNavigationKey(getPlaybackKey());
    }

    protected void updateNavigationKey(String key) {
        if (mService != null) mService.setNavigationCallback(getNavigationCallback(), key);
    }

    protected boolean isAudioOnly() {
        return audioOnly;
    }

    protected void setAudioOnly(boolean audioOnly) {
        this.audioOnly = audioOnly;
    }

    protected boolean isStop() {
        return stop;
    }

    protected void setStop(boolean stop) {
        this.stop = stop;
    }

    protected boolean isLock() {
        return lock;
    }

    protected void setLock(boolean lock) {
        this.lock = lock;
    }

    protected abstract PlaybackService.NavigationCallback getNavigationCallback();

    protected abstract PlayerSeekView getSeekView();

    protected abstract PlayerView getPlayerView();

    protected abstract String getPlaybackKey();

    protected boolean isOwner() {
        String key = getPlaybackKey();
        return key == null || (mService != null && key.equals(player().getKey()));
    }

    protected boolean isBindingOwner() {
        return mService != null && mService.ownsBinding(getNavigationCallback());
    }

    protected boolean hasPlaybackSource() {
        return mService != null && isOwner() && !player().isEmpty();
    }

    protected <T> void observeForever(LiveData<T> liveData, Observer<T> observer) {
        liveData.observeForever(observer);
        foreverObserverRemovers.add(() -> liveData.removeObserver(observer));
    }

    protected <T> void observeWhenServiceReady(LiveData<T> liveData, Observer<T> observer) {
        ServiceReadyObserver<T> serviceObserver = new ServiceReadyObserver<>(observer);
        serviceReadyObservers.add(serviceObserver);
        observeForever(liveData, serviceObserver);
    }

    public void toggleDebugView() {
        getPlayerView().toggleDebugView();
        PlayerSetting.putDebug(getPlayerView().isDebugViewVisible());
    }

    public void onChoose() {
        if (!hasPlaybackSource()) return;
        PlayerManager player = player();
        PlaybackIntent.choose(this, player.getUrl(), player.getHeaders(), player.isVod(), player.getPosition(), player.getMediaTitle());
        setRedirect(true);
    }

    public void onShare(CharSequence title, String url, Map<String, String> headers) {
        PlaybackIntent.share(this, url, headers, title);
        setRedirect(true);
    }

    protected void setSeekNextFocusDown(int id) {
        View timeBar = getSeekView().findViewById(androidx.media3.ui.R.id.exo_progress);
        if (timeBar != null) timeBar.setNextFocusDownId(id);
    }

    protected void setActionFocusBoundary(View view) {
        if (view == null) return;
        if (view.isFocusable() && view.getId() != View.NO_ID) view.setNextFocusDownId(view.getId());
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) setActionFocusBoundary(group.getChildAt(i));
    }

    protected boolean isIdle() {
        return isPlaybackState(Player.STATE_IDLE);
    }

    protected boolean isEnded() {
        return isPlaybackState(Player.STATE_ENDED);
    }

    protected boolean isBuffering() {
        return isPlaybackState(Player.STATE_BUFFERING);
    }

    protected boolean isPaused() {
        return mController != null && !isBuffering() && !isIdle();
    }

    private boolean isPlaybackState(int state) {
        return mController != null && mController.getPlaybackState() == state;
    }

    protected void onServiceConnected() {
    }

    protected void onPrepare() {
    }

    protected void onTracksChanged() {
    }

    protected void onDecodeChanged() {
    }

    protected void onMediaOptionsChanged() {
    }

    protected void onError(String msg) {
    }

    protected void onPlayingChanged(boolean isPlaying) {
    }

    protected void onStateChanged(int state) {
    }

    protected void onSizeChanged(VideoSize size) {
    }

    protected void onReclaim() {
    }

    protected long startPositionMs() {
        return C.TIME_UNSET;
    }

    protected boolean seekTo(long deltaMs) {
        if (mController == null) return false;
        // The controller masks each requested position immediately. The service
        // may still expose the old position until its queued seek is executed.
        boolean wasPlaying = mController.getPlayWhenReady();
        long targetMs = Math.max(0, mController.getCurrentPosition() + deltaMs);
        long durationMs = mController.getDuration();
        boolean seekToEnd = durationMs > 0 && targetMs >= durationMs;
        mController.seekTo(seekToEnd ? durationMs : targetMs);
        // A delayed seek can run after the user has pressed pause. Preserve the
        // state from before the seek instead of reviving playback underneath
        // that explicit pause.
        if (!seekToEnd && wasPlaying) mController.play();
        return seekToEnd;
    }

    protected void startPlayer(String key, Result result, boolean useParse, long timeout, MediaMetadata metadata) {
        startPlayer(key, result, useParse, timeout, startPositionMs(), metadata);
    }

    protected void startPlayer(String key, Result result, boolean useParse, long timeout, long startPositionMs, MediaMetadata metadata) {
        String error = getPlaybackError(result);
        if (error != null) onError(error);
        else startPlayerInternal(key, result, useParse, timeout, startPositionMs, metadata);
    }

    @Nullable
    private String getPlaybackError(Result result) {
        if (result.hasMsg()) return result.getMsg();
        if (result.getRealUrl().isEmpty()) return ResUtil.getString(R.string.error_play_url);
        if (result.getDrm() != null && !FrameworkMediaDrm.isCryptoSchemeSupported(result.getDrm().getUUID())) return ResUtil.getString(R.string.error_play_drm);
        return null;
    }

    /** Whether an address refused by its server is not asked for again by the player (PlaySpec). */
    protected boolean isRefusalFinal() {
        return false;
    }

    // The pages of the player on the screen now; two for a moment when one follows the other.
    private static int seen;

    /** 后台播放 is off and no page of the player is on the screen: started from a phone, the film would play without a picture. */
    public static boolean isHeld() {
        return PlayerSetting.isBackgroundOff() && seen == 0;
    }

    /** 后台播放 is off and the page is not to be seen: a film that is only now ready to start would play without a picture. */
    private boolean isHeldBack() {
        return PlayerSetting.isBackgroundOff() && !getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED);
    }

    /**
     * What was to start does not, and is forgotten: seen again, the page finds the player without its film (shouldReclaim)
     * and asks its source for the address anew, which may have expired meanwhile. The film that was paused as the page went
     * is not touched by this, unless it is the one the user had just left for another episode.
     */
    private void holdBack(String what) {
        DiagnosticLog.write(this, "playback_held", "what=" + what);
        if (isOwner()) player().dropPending();
    }

    /** startPositionMs: where it would have started. For a page that cannot ask for the address again. */
    protected void onHeldBack(long startPositionMs) {
    }

    private void startPlayerInternal(String key, Result result, boolean useParse, long timeout, long startPositionMs, MediaMetadata metadata) {
        if (isHeldBack()) {
            holdBack("start");
            onHeldBack(startPositionMs);
            return;
        }
        attachPlayerView();
        updateNavigationKey(key);
        if (result.needParse() || useParse) player().parse(key, result, useParse, metadata, startPositionMs, isRefusalFinal());
        else player().start(PlaySpec.from(result, key, metadata).setRefusalFinal(isRefusalFinal()), timeout, startPositionMs);
    }

    private void bindPlaybackService() {
        startPlaybackService();
        bindService(new Intent(this, PlaybackService.class).setAction(PlaybackService.LOCAL_BIND_ACTION), this, BIND_AUTO_CREATE);
        buildControllerAsync();
        bound = true;
    }

    /**
     * Started as well as bound, so playback outlives the binding. Android 12+ refuses the start while the
     * app counts as in the background (BackgroundServiceStartNotAllowedException, an IllegalStateException):
     * a Lenovo tablet's player page was created that way and the app ended (3.7.3, 2026-12-15). The binding
     * still creates the service; the start is asked again when the page is visible (onStart, onResume).
     */
    private void startPlaybackService() {
        if (serviceStarted) return;
        try {
            startService(new Intent(this, PlaybackService.class));
            serviceStarted = true;
        } catch (IllegalStateException refused) {
            DiagnosticLog.write(this, "playback_service_refused", refused.getClass().getSimpleName());
        }
    }

    private void buildControllerAsync() {
        SessionToken token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        mControllerFuture = new MediaController.Builder(this, token).setListener(this).buildAsync();
        mControllerFuture.addListener(this::onControllerConnected, ContextCompat.getMainExecutor(this));
    }

    private void onControllerConnected() {
        try {
            mController = mControllerFuture.get();
            getSeekView().setPlayer(mController);
            mController.addListener(this);
            updateKeyIncrement();
        } catch (Exception ignored) {
        }
    }

    private void addSeekListener() {
        getSeekView().getTimeBar().addListener(new TimeBar.OnScrubListener() {
            @Override
            public void onScrubStart(@NonNull TimeBar timeBar, long position) {
                // Keep the user's play intent while buffering.  isPlaying() is
                // false during a normal rebuffer, so using it here would make a
                // scrub silently leave a still-playing item paused once data
                // arrives.  playWhenReady is also the state used by seekTo(),
                // and goes false immediately when the user presses Pause.
                wasPlayingBeforeScrub = mController != null && mController.getPlayWhenReady();
                PlaybackActivity.this.setScrubbing(true);
            }

            @Override
            public void onScrubMove(@NonNull TimeBar timeBar, long position) {
                PlaybackActivity.this.setScrubbing(true);
            }

            @Override
            public void onScrubStop(@NonNull TimeBar timeBar, long position, boolean canceled) {
                PlaybackActivity.this.onScrubStop(canceled);
            }
        });
    }

    protected boolean isScrubbing() {
        return scrubbing;
    }

    protected void onScrubStop(boolean canceled) {
        // A pause received during the gesture takes precedence over the state
        // captured at its start. Seeking must not revive that paused playback.
        if (!canceled && wasPlayingBeforeScrub && mController != null && mController.getPlayWhenReady()
                && mController.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) mController.play();
        wasPlayingBeforeScrub = false;
        setScrubbing(false);
    }

    private void setScrubbing(boolean scrubbing) {
        if (this.scrubbing == scrubbing) return;
        this.scrubbing = scrubbing;
        onScrubbingChanged(scrubbing);
    }

    protected void onScrubbingChanged(boolean scrubbing) {
    }

    private void updateKeyIncrement() {
        long durationMs = mController == null ? C.TIME_UNSET : mController.getDuration();
        long incrementMs = getKeyTimeIncrementMs(durationMs);
        TimeBar timeBar = getSeekView().getTimeBar();
        timeBar.setKeyTimeIncrement(incrementMs);
    }

    private long getKeyTimeIncrementMs(long durationMs) {
        if (durationMs > TimeUnit.HOURS.toMillis(3)) {
            return TimeUnit.MINUTES.toMillis(5);
        } else if (durationMs > TimeUnit.MINUTES.toMillis(30)) {
            return TimeUnit.MINUTES.toMillis(1);
        } else if (durationMs > TimeUnit.MINUTES.toMillis(15)) {
            return TimeUnit.SECONDS.toMillis(30);
        } else if (durationMs > TimeUnit.MINUTES.toMillis(10)) {
            return TimeUnit.SECONDS.toMillis(15);
        } else {
            return TimeUnit.SECONDS.toMillis(10);
        }
    }

    private PendingIntent buildSessionIntent() {
        Intent intent = new Intent(this, getClass()).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private boolean shouldReclaim() {
        return mService != null && !isOwner();
    }

    private void resumePlayback() {
        if (shouldReclaim()) reclaimPlayback();
        else attachPlayerView();
    }

    private void reclaimPlayback() {
        detachPlayerView();
        onReclaim();
    }

    private void claimBinding() {
        if (mService == null) return;
        mService.claimBinding(getNavigationCallback(), this::closePiP);
        mService.setSessionActivity(buildSessionIntent());
    }

    private boolean canActivate() {
        return mService != null && !isFinishing() && getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED);
    }

    private boolean canDispatch() {
        return !isFinishing() && isBindingOwner();
    }

    private void activateService() {
        if (!canActivate()) return;
        claimBinding();
        if (!isRedirect()) updateNavigationKey();
        dispatchPendingObservers();
        initService();
    }

    private void initService() {
        if (initialized) return;
        initialized = true;
        onServiceConnected();
    }

    private void closePiP() {
        if (!isInPictureInPictureMode()) return;
        detach();
        finish();
    }

    private void attachPlayerView() {
        if (mService != null) syncPlayerView(player().getPlayer());
    }

    private void detachPlayerView() {
        setViewPlayer(null);
    }

    private void syncPlayerView(Player player) {
        setViewPlayer(player);
        syncDanmakuSource();
    }

    /** An MPV that hangs keeps the window it had, and no other player can draw on that one: the view gets a new one. */
    private void setViewPlayer(@Nullable Player player) {
        PlayerView playerView = getPlayerView();
        Player before = playerView.getPlayer();
        playerView.setPlayer(player);
        if (before != player && before instanceof MpvPlayer && !MpvPlayer.isResponding()) playerView.renewSurface();
    }

    private void configurePlayerView() {
        PlayerView playerView = getPlayerView();
        playerView.setRender(PlayerSetting.getRender());
        playerView.setDanmakuOkHttpClient(OkHttp.player());
        playerView.setDanmakuEnabled(DanmakuSetting.isShow());
        playerView.setDanmakuConfig(DanmakuSetting.getConfig());
        playerView.getDanmakuController().setListener(new DanmakuController.Listener() {
            @Override
            public void onLoadStarted(Uri uri) {
                App.removeCallbacks(mDanmakuExpired);
                App.post(mDanmakuExpired, DANMAKU_LOAD_MS);
                mDanmakuLoaded = -1;
                onDanmakuLoading();
            }

            @Override
            public void onLoadCancelled(Uri uri) {
                App.removeCallbacks(mDanmakuExpired);
            }

            @Override
            public void onLoadCompleted(Uri uri, int count) {
                mDanmakuRetries = 0;
                App.removeCallbacks(mDanmakuExpired);
                DiagnosticLog.write(App.get(), "danmaku_load", "outcome=ok count=" + count + danmakuFrom());
                PlaySpec spec = mDanmakuSpec;
                mDanmakuLoaded = count;
                if (count > 0 && isDanmakuOf(spec, uri)) onDanmakuLoaded(count);
                // Posted: the next danmaku is set on the view that is still inside this callback.
                if (count == 0) App.post(() -> replaceEmptyDanmaku(spec, uri, false));
            }

            @Override
            public void onLoadError(Uri uri, IOException error) {
                App.removeCallbacks(mDanmakuExpired);
                DiagnosticLog.write(App.get(), "danmaku_load", "outcome=" + NetTrace.reason(error) + danmakuFrom());
                PlaySpec spec = mDanmakuSpec;
                if (mDanmakuRetries++ < DANMAKU_RETRIES) App.post(mDanmakuRetry, DANMAKU_RETRY_MS);
                else App.post(() -> replaceEmptyDanmaku(spec, uri, true));
            }
        });
        SubtitleSetting.applyStyle(this, playerView.getSubtitleView());
    }

    /** Danmaku was switched on or off, or another one is shown. */
    protected void onDanmakuChanged() {
    }

    protected void onDanmakuLoading() {
    }

    /** What is shown has this many comments, never 0. */
    protected void onDanmakuLoaded(int count) {
    }

    /** What is shown was empty, or failed to load, retries included, and nothing else of this address takes its place. */
    protected void onDanmakuGone(boolean failed) {
    }

    /** Which danmaku a load was: the source's own, the app's search or one a plugin pushed. */
    private String danmakuFrom() {
        return mService == null || !isOwner() ? "" : " from=" + player().getSelectedDanmakuOrigin();
    }

    private boolean isDanmakuOf(PlaySpec spec, Uri uri) {
        return spec != null && spec == playSpec() && uri.equals(player().getSelectedDanmakuUri());
    }

    /** This play's next danmaku, when the one shown had nothing or failed; the log says which took over. */
    private void replaceEmptyDanmaku(PlaySpec spec, Uri uri, boolean failed) {
        if (!isDanmakuOf(spec, uri)) return;
        if (player().replaceEmptyDanmaku(uri)) DiagnosticLog.write(App.get(), "danmaku_next", "from=" + player().getSelectedDanmakuOrigin());
        else onDanmakuGone(failed);
    }

    private void syncDanmakuSource() {
        if (mService == null || !isOwner()) return;
        setDanmakuSource(player().getSelectedDanmakuUri());
    }

    private void setDanmakuSource(Uri uri) {
        if (uri == null) {
            App.removeCallbacks(mDanmakuRetry, mDanmakuExpired);
            mDanmakuLoaded = -1;
        }
        PlaySpec spec = playSpec();
        boolean anew = spec != mDanmakuSpec;
        // The view keeps what it has loaded, or is still loading, for the same danmaku address. That is right for the
        // same episode at another play address, but not for the next one: a plugin may give one address of its own for all
        // of them. Nor for one found empty: the new address would never hear that it has none.
        if (uri != null && anew && (mDanmakuLoaded == 0 || mDanmakuSpec == null || !mDanmakuSpec.isSameEpisode(spec))) getPlayerView().setDanmakuSource(null);
        mDanmakuSpec = spec;
        getPlayerView().setDanmakuSource(uri);
        // Kept, it says nothing again, and may have been loaded while no address was there to tell it to.
        if (anew && mDanmakuLoaded > 0) onDanmakuLoaded(mDanmakuLoaded);
    }

    /**
     * A source's danmaku is its plugin's local proxy, and the plugin can hold the response open for good
     * in its native code (LDPlayer: nothing after 75s, a read timeout never fires on the open stream).
     * Danmaku then just never came, without a word.
     */
    private void onDanmakuExpired() {
        DiagnosticLog.write(App.get(), "danmaku_load", "outcome=expired" + danmakuFrom());
        Uri expired = mService == null || !isOwner() ? null : player().getSelectedDanmakuUri();
        if (isOwner()) getPlayerView().setDanmakuSource(null);
        if (expired != null) replaceEmptyDanmaku(mDanmakuSpec, expired, true);
    }

    private void releasePlaybackService() {
        App.removeCallbacks(mDanmakuRetry, mDanmakuExpired);
        if (mService != null) releaseService(isOwner());
        detach();
    }

    private void releaseService(boolean playbackOwner) {
        mService.removePlayerCallback(mPlayerCallback);
        if (!mService.releaseBinding(getNavigationCallback())) return;
        if (shouldKeepServiceAlive()) keepServiceAlive(playbackOwner);
        else mService.shutdown();
    }

    private boolean shouldKeepServiceAlive() {
        return mService.hasMediaClient() || mService.hasPlayerCallback();
    }

    private void keepServiceAlive(boolean playbackOwner) {
        if (playbackOwner) mService.suspend();
        mService.resetSessionActivity();
    }

    private void detach() {
        releaseController();
        releaseBinding();
    }

    private void pausePlayback() {
        if (mController != null) mController.pause();
        else if (mService != null) player().pause();
    }

    private void releaseController() {
        if (mControllerFuture != null) MediaController.releaseFuture(mControllerFuture);
        if (mController != null) mController.removeListener(this);
        if (mController != null) getSeekView().setPlayer(null);
        mControllerFuture = null;
        mController = null;
    }

    private void releaseBinding() {
        if (!bound) return;
        bound = false;
        if (mService != null) mService.removePlayerCallback(mPlayerCallback);
        unbindService(this);
        mService = null;
    }

    private void clearObservers() {
        foreverObserverRemovers.forEach(Runnable::run);
        foreverObserverRemovers.clear();
        serviceReadyObservers.clear();
    }

    private void dispatchPendingObservers() {
        if (!canDispatch()) return;
        serviceReadyObservers.forEach(ServiceReadyObserver::dispatch);
    }

    private final PlaybackService.PlayerCallback mPlayerCallback = new PlaybackService.PlayerCallback() {

        @Override
        public void onPrepare() {
            if (isOwner()) PlaybackActivity.this.onPrepare();
        }

        @Override
        public void onTracksChanged() {
            if (isOwner()) PlaybackActivity.this.onTracksChanged();
            if (PlayerSetting.isDebug() && !getPlayerView().isDebugViewVisible()) getPlayerView().toggleDebugView();
        }

        @Override
        public void onDecodeChanged() {
            if (isOwner()) PlaybackActivity.this.onDecodeChanged();
        }

        @Override
        public void onMediaOptionsChanged() {
            if (isOwner()) PlaybackActivity.this.onMediaOptionsChanged();
        }

        @Override
        public void onError(String msg) {
            if (isOwner()) PlaybackActivity.this.onError(msg);
        }

        @Override
        public void onPlayerRebuild(Player player) {
            if (isOwner()) syncPlayerView(player);
        }

        @Override
        public void onDanmakuSourceChanged(Uri uri) {
            mDanmakuRetries = 0;
            App.removeCallbacks(mDanmakuRetry);
            if (isOwner()) setDanmakuSource(uri);
            // Also while a retry's address is awaited and nothing plays: a search may be under way.
            PlaybackActivity.this.onDanmakuChanged();
        }

        @Override
        public void onDanmakuConfigChanged(DanmakuConfig config) {
            if (isOwner()) getPlayerView().setDanmakuConfig(config);
        }

        @Override
        public void onDanmakuEnabledChanged(boolean enabled) {
            // Also while an address is awaited: nothing says it again when that is there.
            getPlayerView().setDanmakuEnabled(enabled);
        }

        @Override
        public void onDanmakuSent(String text) {
            if (isOwner()) getPlayerView().sendDanmaku(text);
        }
    };

    @Override
    protected void initView(Bundle savedInstanceState) {
        super.initView(savedInstanceState);
        configurePlayerView();
        bindPlaybackService();
        addSeekListener();
    }

    @Override
    public void onEvents(@NonNull Player player, @NonNull Player.Events events) {
        if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_AVAILABLE_COMMANDS_CHANGED)) updateKeyIncrement();
    }

    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
        if (!isOwner()) return;
        if (isPlaying) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else if (!isBuffering()) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        onPlayingChanged(isPlaying);
    }

    @Override
    public void onPlaybackStateChanged(int state) {
        if (isOwner()) onStateChanged(state);
    }

    @Override
    public void onVideoSizeChanged(@NonNull VideoSize size) {
        if (isOwner()) onSizeChanged(size);
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        mService = ((PlaybackService.LocalBinder) binder).getService();
        mService.addPlayerCallback(mPlayerCallback);
        activateService();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        initialized = false;
        mService = null;
    }

    @Override
    protected void onStart() {
        super.onStart();
        seen++;
        startPlaybackService();
        activateService();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // A plugin dialog takes focus; answer the cloud-drive chooser so its QR shows directly.
        if (!hasFocus) com.fongmi.android.tv.cloudlogin.CloudLoginChooser.onFocusLost(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        startPlaybackService();
        claimBinding();
        setRedirect(false);
        dispatchPendingObservers();
        resumePlayback();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isRedirect()) pausePlayback();
    }

    @Override
    protected void onStop() {
        super.onStop();
        seen--;
        // A page without a key has started nothing (a live page whose list is still loading): the film would be another page's,
        // opened over it.
        if (getPlaybackKey() != null && isOwner() && (isFinishing() || PlayerSetting.isBackgroundOff())) {
            pausePlayback();
            // Its address is still being looked for on a web page, and would start the film by itself.
            if (mService != null && player().isParsing()) holdBack("parse");
        }
        if (!isInPictureInPictureMode()) detachPlayerView();
    }

    @Override
    protected void onDestroy() {
        clearObservers();
        detachPlayerView();
        super.onDestroy();
        releasePlaybackService();
    }

    private final class ServiceReadyObserver<T> implements Observer<T> {

        private final Observer<T> observer;
        private T pendingValue;
        private boolean pending;

        private ServiceReadyObserver(Observer<T> observer) {
            this.observer = observer;
        }

        @Override
        public void onChanged(T value) {
            if (!canDispatch()) {
                pendingValue = value;
                pending = true;
            } else {
                deliver(value);
            }
        }

        private void deliver(T value) {
            pendingValue = null;
            pending = false;
            observer.onChanged(value);
        }

        private void dispatch() {
            if (pending) deliver(pendingValue);
        }
    }
}
