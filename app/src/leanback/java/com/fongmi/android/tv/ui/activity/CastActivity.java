package com.fongmi.android.tv.ui.activity;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;

import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.ui.PlayerSeekView;
import androidx.media3.ui.PlayerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.databinding.ActivityCastBinding;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.dlna.CastAction;
import com.fongmi.android.tv.dlna.CastRetryBudget;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.playback.MediaSeekPolicy;
import com.fongmi.android.tv.playback.PlaybackAction;
import com.fongmi.android.tv.player.media.MediaItemFactory;
import com.fongmi.android.tv.service.DLNARendererService;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.ui.custom.CustomKeyDownVod;
import com.fongmi.android.tv.ui.dialog.PlayerEngineDialog;
import com.fongmi.android.tv.ui.dialog.SpeedSettingDialog;
import com.fongmi.android.tv.ui.dialog.TrackDialog;
import com.fongmi.android.tv.utils.Clock;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Traffic;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import org.jupnp.support.contentdirectory.DIDLParser;

public class CastActivity extends PlaybackActivity implements CustomKeyDownVod.Listener {

    private final Object mDlnaOwner = new Object();
    private final CastRetryBudget mRetries = new CastRetryBudget();
    private ActivityCastBinding mBinding;
    private DLNARendererService mRenderer;
    private CustomKeyDownVod mKeyDown;
    private String mPlaybackKey;
    private CastAction mAction;
    private Runnable mR1;
    private Runnable mR2;
    private Clock mClock;
    private boolean bound;
    private long mLeftAt = C.TIME_UNSET;
    private int scale;

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityCastBinding.inflate(getLayoutInflater());
    }

    @Override
    protected PlaybackService.NavigationCallback getNavigationCallback() {
        return mNavigationCallback;
    }

    @Override
    protected String getPlaybackKey() {
        return mPlaybackKey;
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
        mBinding.control.action.decode.setText(player().getDecodeText());
        setAction(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!intent.hasExtra(CastAction.KEY_EXTRA)) return;
        setIntent(intent);
        if (mRenderer != null) mRenderer.activateDlna(mDlnaOwner);
        // A second cast can come while the page is still opening: with no player yet, onServiceConnected starts this one.
        if (service() != null) setAction(intent);
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        // Before the player (super): the film starts as soon as that is there, and the renderer knows where a phone wants it to begin.
        bound = bindService(new Intent(this, DLNARendererService.class), mRendererConnection, Context.BIND_AUTO_CREATE);
        super.initView(savedInstanceState);
        mClock = Clock.create(mBinding.widget.clock);
        mKeyDown = CustomKeyDownVod.create(this);
        mKeyDown.setFull(true);
        mR1 = this::hideControl;
        mR2 = this::setTraffic;
        setVideoView();
    }

    @Override
    @SuppressLint("ClickableViewAccessibility")
    protected void initEvent() {
        mBinding.control.action.text.setOnClickListener(this::onTrack);
        mBinding.control.action.audio.setOnClickListener(this::onTrack);
        mBinding.control.action.video.setOnClickListener(this::onTrack);
        mBinding.control.action.scale.setOnClickListener(view -> onScale());
        mBinding.control.action.speed.setOnClickListener(view -> onSpeed());
        mBinding.control.action.reset.setOnClickListener(view -> onReset());
        mBinding.control.action.player.setOnClickListener(view -> onPlayer());
        mBinding.control.action.decode.setOnClickListener(view -> onDecode());
        mBinding.control.action.speed.setOnLongClickListener(view -> onSpeedLong());
        mBinding.video.setOnTouchListener((view, event) -> mKeyDown.onTouchEvent(view, event));
    }

    private void setVideoView() {
        setSeekNextFocusDown(R.id.reset);
        setScale(scale = PlayerSetting.getScale());
        setActionFocusBoundary(mBinding.control.action.getRoot());
        PlayerEngineDialog.setText(mBinding.control.action.player);
    }

    private String getName() {
        try {
            return new DIDLParser().parse(mAction.getCurrentURIMetaData()).getItems().get(0).getTitle();
        } catch (Exception e) {
            return mAction.getCurrentURI();
        }
    }

    private void setAction(Intent intent) {
        mAction = intent.getParcelableExtra(CastAction.KEY_EXTRA);
        if (mAction == null) return;
        cancelPendingSeek();
        mBinding.widget.title.setText(getName());
        mBinding.widget.title.setSelected(true);
        resetMedia();
        start(0);
    }

    private void resetMedia() {
        cancelPendingSeek();
        mRetries.reset();
        hideError();
        hideControl();
        player().setSpeed(1.0f);
        player().setRepeatOne(false);
    }

    /**
     * The place is handed over with the film, as on the detail page: MPV takes no seek until a file is loaded. It is not kept
     * here: when the player starts the same film again by itself (another engine, a subtitle, a decoder error) it goes on from where it is.
     */
    private void start(long position) {
        mPlaybackKey = mAction.getCurrentURI();
        long asked = mRenderer == null ? -1 : mRenderer.takeSeekMs(mPlaybackKey);
        if (asked >= 0) DiagnosticLog.write(App.get(), "cast_seek", "at=start positionMs=" + asked);
        long from = asked >= 0 ? asked : position;
        startPlayer(mPlaybackKey, mAction.result(), false, Constant.TIMEOUT_PLAY, from > 0 ? from : C.TIME_UNSET, buildMetadata());
    }

    private void setPlaybackMode() {
        PlayerEngineDialog.setText(mBinding.control.action.player, player());
        mBinding.control.action.decode.setText(player().getDecodeText());
    }

    private void setScale(int scale) {
        mBinding.player.setResizeMode(scale);
        mBinding.control.action.scale.setText(ResUtil.getStringArray(R.array.select_scale)[scale]);
    }

    private void onScale() {
        String[] array = ResUtil.getStringArray(R.array.select_scale);
        scale = scale == array.length - 1 ? 0 : ++scale;
        setScale(scale);
    }

    private void onSpeed() {
        SpeedSettingDialog.create().player(player()).show(this);
        hideControl();
    }

    private boolean onSpeedLong() {
        PlaybackAction.toggleSpeed(player(), mBinding.widget.message);
        return true;
    }

    private void onReset() {
        cancelPendingSeek();
        if (player().isEmpty()) return;
        start(player().getPosition());
    }

    private void onPlayer() {
        PlayerEngineDialog.show(this, mBinding.control.action.player, player());
        hideControl();
    }

    private void onDecode() {
        if (player().isEmpty()) return;
        player().toggleDecode(getPlaybackKey());
    }

    private void onTrack(View view) {
        TrackDialog.create().type(Integer.parseInt(view.getTag().toString())).player(player()).view(mBinding.player.getSubtitleView()).show(this);
        hideControl();
    }

    private void onToggle() {
        if (isVisible(mBinding.control.getRoot())) hideControl();
        else showControl();
    }

    private void showProgress() {
        mBinding.progress.getRoot().setVisibility(View.VISIBLE);
        App.post(mR2, 0);
        hideCenter();
        hideError();
    }

    private void hideProgress() {
        mBinding.progress.getRoot().setVisibility(View.GONE);
        App.removeCallbacks(mR2);
        Traffic.reset();
    }

    private void showError(String text) {
        PlaybackAction.hideSpeedHint(mBinding.widget.message);
        // The bubble of a seek lies over the failure text, and nothing took it away any more once the film was given up.
        hideCenter();
        mBinding.widget.error.setVisibility(View.VISIBLE);
        mBinding.widget.text.setText(text);
        hideProgress();
    }

    private void hideError() {
        mBinding.widget.error.setVisibility(View.GONE);
        mBinding.widget.text.setText("");
    }

    private void showInfo() {
        mBinding.widget.top.setVisibility(View.VISIBLE);
        mBinding.widget.center.setVisibility(View.VISIBLE);
        mBinding.widget.duration.setText(player().getDurationTime());
        mBinding.widget.position.setText(player().getPositionTime(0));
    }

    private void hideInfo() {
        mBinding.widget.top.setVisibility(View.GONE);
        mBinding.widget.center.setVisibility(View.GONE);
    }

    private void showControl() {
        mBinding.control.getRoot().setVisibility(View.VISIBLE);
        mBinding.control.action.reset.requestFocus();
        setR1Callback();
    }

    private void hideControl() {
        mBinding.control.getRoot().setVisibility(View.GONE);
        App.removeCallbacks(mR1);
    }

    private void hideCenter() {
        mBinding.widget.action.setImageResource(R.drawable.ic_widget_play);
        hideInfo();
    }

    /** As on the detail page: the spinner a seek's bubble stood in for comes back while the film still loads. */
    private void hideSeek() {
        hideCenter();
        if (!isVisible(mBinding.widget.error) && isBuffering()) showProgress();
    }

    private void setTraffic() {
        Traffic.setSpeed(mBinding.progress.traffic);
        App.post(mR2, 1000);
    }

    private void setR1Callback() {
        if (isScrubbing()) return;
        App.post(mR1, Constant.INTERVAL_HIDE);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (event.getType() == RefreshEvent.Type.PLAYER) onReset();
        else if (event.getType() == RefreshEvent.Type.SUBTITLE) player().setSub(Sub.from(event.getPath()));
    }

    private void setTrackVisible() {
        mBinding.control.action.text.setVisibility(player().haveTrack(C.TRACK_TYPE_TEXT) || player().isVod() ? View.VISIBLE : View.GONE);
        mBinding.control.action.audio.setVisibility(player().haveTrack(C.TRACK_TYPE_AUDIO) ? View.VISIBLE : View.GONE);
        mBinding.control.action.video.setVisibility(player().haveTrack(C.TRACK_TYPE_VIDEO) ? View.VISIBLE : View.GONE);
    }

    private MediaMetadata buildMetadata() {
        String title = mBinding.widget.title.getText().toString();
        return MediaItemFactory.buildMetadata(title, "", "", "");
    }

    private void onPaused() {
        controller().pause();
    }

    private void onPlay() {
        if (isEnded()) controller().seekTo(0);
        if (!player().isEmpty() && isIdle()) controller().prepare();
        controller().play();
    }

    private final ServiceConnection mRendererConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (!bound) return;
            mRenderer = ((DLNARendererService.LocalBinder) binder).getService();
            mRenderer.activateDlna(mDlnaOwner);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            mRenderer = null;
        }
    };

    private final PlaybackService.NavigationCallback mNavigationCallback = new PlaybackService.NavigationCallback() {
        @Override
        public String kind() {
            return "cast";
        }

        @Override
        public void onStop() {
            finish();
        }
    };

    @Override
    protected void onPrepare() {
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
    protected void onError(String msg) {
        cancelPendingSeek();
        if (retryInPlace()) return;
        if (mRenderer != null) mRenderer.notifyError();
        player().resetTrack();
        player().reset();
        player().stop();
        showError(msg);
    }

    /** What was playing goes on where it stopped, as on the detail page; to the phone it is loading meanwhile. */
    private boolean retryInPlace() {
        if (mAction == null || player().isEmpty() || !mRetries.take(SystemClock.elapsedRealtime())) return false;
        long position = player().isLive() ? 0 : player().getPosition();
        DiagnosticLog.write(App.get(), "playback_retry", "cast positionMs=" + position);
        start(position);
        return true;
    }

    @Override
    protected void onStateChanged(int state) {
        switch (state) {
            case Player.STATE_BUFFERING:
                showProgress();
                break;
            case Player.STATE_READY:
                hideProgress();
                player().reset();
                mRetries.ready(SystemClock.elapsedRealtime());
                break;
            case Player.STATE_ENDED:
                cancelPendingSeek();
                // As on the detail page: a seek to the end while the film still loads comes here without a READY.
                hideProgress();
                checkEnded();
                break;
        }
    }

    private void checkEnded() {
        CastAction next = mRenderer != null ? mRenderer.consumeNext() : null;
        if (next == null) return;
        mAction = next;
        mBinding.widget.title.setText(getName());
        mBinding.widget.title.setSelected(true);
        resetMedia();
        start(0);
    }

    @Override
    protected void onSizeChanged(VideoSize size) {
        mBinding.widget.size.setText(player().getSizeText());
    }

    @Override
    protected void onPlayingChanged(boolean isPlaying) {
        if (isPlaying) {
            hideCenter();
        } else if (isPaused()) {
            showInfo();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        com.fongmi.android.tv.diagnostics.ExternalControl.key(this, event);
        if (KeyUtil.isMenuKey(event)) onToggle();
        if (isVisible(mBinding.control.getRoot())) setR1Callback();
        if (handleMediaSeekKey(event)) return true;
        if (isGone(mBinding.control.getRoot()) && mKeyDown.hasEvent(event) && service() != null) return mKeyDown.onKeyDown(event);
        return super.dispatchKeyEvent(event);
    }

    private boolean handleMediaSeekKey(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_MEDIA_FAST_FORWARD && code != KeyEvent.KEYCODE_MEDIA_REWIND) return false;
        // The native time bar owns the position while scrubbing. Consume the
        // media key without applying a competing seek to the same controller.
        if (!hasCastPlayback() || isScrubbing()) return true;
        if (event.getAction() == KeyEvent.ACTION_UP) {
            long intervalMs = MediaSeekPolicy.intervalMs(event.getEventTime() - event.getDownTime(), event.getRepeatCount());
            // Keep Cast in the same 250 ms coalescing path as VOD DPAD/media
            // keys. MediaController seek calls are queued by the service, so
            // issuing each press directly can otherwise read the old position
            // and collapse a rapid sequence into one jump.
            mKeyDown.onMediaSeek(code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ? intervalMs : -intervalMs);
        }
        return true;
    }

    @Override
    public void onSeeking(long time) {
        if (service() == null || player().isEmpty()) return;
        mBinding.widget.center.setVisibility(View.VISIBLE);
        mBinding.widget.duration.setText(player().getDurationTime());
        mBinding.widget.position.setText(player().getPositionTime(time));
        mBinding.widget.action.setImageResource(time > 0 ? R.drawable.ic_widget_forward : R.drawable.ic_widget_rewind);
        hideProgress();
    }

    @Override
    public void onSeekEnd(long time) {
        if (time == 0 || !hasCastPlayback() || isScrubbing()) {
            mKeyDown.reset();
            hideSeek();
            return;
        }
        mKeyDown.reset();
        seekTo(time);
        // As on the detail page: over the words of a failure nothing else would take the bubble away.
        if (isBuffering() || isVisible(mBinding.widget.error)) hideSeek();
    }

    @Override
    protected void onScrubbingChanged(boolean scrubbing) {
        if (scrubbing) {
            cancelPendingSeek();
            hideSeek();
            App.removeCallbacks(mR1);
        } else if (isVisible(mBinding.control.getRoot())) {
            setR1Callback();
        }
    }

    @Override
    public void onSpeedUp() {
        if (!player().isPlaying()) return;
        PlaybackAction.startSpeedPress(player(), mBinding.widget.message);
    }

    @Override
    public void onSpeedEnd() {
        PlaybackAction.hideSpeedHint(mBinding.widget.message);
        player().setSpeed(1.0f);
    }

    @Override
    public void onKeyUp() {
        showControl();
    }

    @Override
    public void onKeyDown() {
        showControl();
    }

    @Override
    public void onKeyCenter() {
        if (controller() == null || service() == null) return;
        mKeyDown.commitPendingSeek();
        // Seeking can enter BUFFERING while playback is still requested. Use
        // the controller's intent so Center also pauses that pending playback.
        if (controller().getPlayWhenReady()) onPaused();
        else onPlay();
        hideControl();
    }

    @Override
    public void onSingleTap() {
        onToggle();
    }

    @Override
    public void onDoubleTap() {
        onKeyCenter();
    }

    @Override
    protected void onStart() {
        super.onStart();
        mClock.stop().start();
    }

    @Override
    protected void onPause() {
        // onStop can be delayed while another surface takes focus. Revoke the
        // queued directional seek at the first lifecycle boundary instead.
        cancelPendingSeek();
        hideSeek();
        mLeftAt = place();
        super.onPause();
    }

    /** Where the cast film is, or unset when there is none under way: the phone has stopped it, it has ended or failed. */
    private long place() {
        if (mAction == null || !hasPlaybackSource() || isIdle() || isEnded()) return C.TIME_UNSET;
        return player().isLive() ? 0 : player().getPosition();
    }

    /** The phone cannot be asked for the address again: it starts from here once the page is seen (onReclaim). */
    @Override
    protected void onHeldBack(long startPositionMs) {
        mLeftAt = startPositionMs == C.TIME_UNSET ? 0 : startPositionMs;
    }

    /** A film pushed or shared over this page has had the player: the cast one goes on where it was. With none under way there is nothing left to show. */
    @Override
    protected void onReclaim() {
        if (mLeftAt != C.TIME_UNSET) start(mLeftAt);
        else finish();
    }

    @Override
    protected void onStop() {
        // A delayed directional seek belongs to the visible Cast page. Drop
        // it when the activity is hidden so it cannot affect a later action.
        cancelPendingSeek();
        super.onStop();
        if (PlayerSetting.isBackgroundOff()) mClock.stop();
    }

    @Override
    protected void onBackInvoked() {
        cancelPendingSeek();
        if (isVisible(mBinding.control.getRoot())) {
            hideControl();
        } else if (isVisible(mBinding.widget.center)) {
            hideSeek();
        } else {
            super.onBackInvoked();
        }
    }

    private void releaseRenderer() {
        if (mRenderer != null) mRenderer.deactivateDlna(mDlnaOwner);
        if (bound) unbindService(mRendererConnection);
        mRenderer = null;
        bound = false;
    }

    @Override
    protected void onDestroy() {
        cancelPendingSeek();
        mClock.release();
        releaseRenderer();
        App.removeCallbacks(mR1, mR2);
        super.onDestroy();
    }

    private void cancelPendingSeek() {
        if (mKeyDown != null) mKeyDown.cancelPendingSeek();
    }

    private boolean hasCastPlayback() {
        return controller() != null && service() != null && !player().isEmpty();
    }
}
