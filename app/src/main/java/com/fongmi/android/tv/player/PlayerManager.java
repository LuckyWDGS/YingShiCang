package com.fongmi.android.tv.player;

import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaChapter;
import androidx.media3.common.MediaEdition;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.ui.danmaku.DanmakuConfig;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.diagnostics.PlaybackHealth;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.bean.Track;
import com.fongmi.android.tv.impl.ParseCallback;
import com.fongmi.android.tv.player.effect.PlayerEffectManager;
import com.fongmi.android.tv.player.effect.audio.AudioEffectBands;
import com.fongmi.android.tv.player.engine.DecodeChoice;
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.player.engine.PlayerEngineFactory;
import com.fongmi.android.tv.player.engine.SoftwareHevcFallback;
import com.fongmi.android.tv.player.media.PlaySpec;
import com.fongmi.android.tv.player.media.MediaItemFactory;
import com.fongmi.android.tv.player.parse.ParseJob;
import com.fongmi.android.tv.player.track.TrackUtil;
import com.fongmi.android.tv.player.track.TrackSelectionState;
import com.fongmi.android.tv.player.mpv.MpvHang;
import com.fongmi.android.tv.player.mpv.MpvPlayerEngine;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.DecodeSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.android.tv.setting.SpeedSetting;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.utils.UrlUtil;
import com.google.common.net.HttpHeaders;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class PlayerManager implements ParseCallback {

    private final PlaybackHealth health = new PlaybackHealth();

    private final PlayerEffectManager effects;
    private final Runnable runnable;
    private final Callback callback;
    private PendingPreload pendingPreload;
    private PlaySpec preloadedSpec;
    private PlayerEngine engine;
    private VideoSize videoSize;
    private ParseJob parseJob;
    private PlaySpec spec;
    private PlaySpec observedSpec;
    private java.util.function.Consumer<Boolean> resourceObservation;
    private Player player;

    private DanmakuConfig danmakuConfig;
    private long pendingStartPositionMs;
    /** Timeout used by the current prepare, including an engine fallback. */
    private long playbackTimeoutMs;
    private boolean danmakuEnabled;
    // The film has been started and not been stopped since.
    private boolean started;
    // The error being reported came from the source's own local server (SourceRefusal), or a web page had its whole time and gave no address.
    private boolean sourceRefused;
    private long parseStartedAt;
    // It was a server's refusal, taken at its first word (RefusedAddressPolicy).
    private boolean addressRefused;
    private final TrackSelectionState trackSelection = new TrackSelectionState();
    private int retry;
    private final DecodeChoice decode = new DecodeChoice(DecodeSetting::isVideoPrefer);
    /** The current PlaySpec that has already had one ephemeral MPV fallback. */
    private PlaySpec softwareHevcFallbackSpec;
    private final SoftwareHevcFallback.ManualSelectionPolicy<PlaySpec> fallbackSelection =
            new SoftwareHevcFallback.ManualSelectionPolicy<>();

    public PlayerManager(Callback callback) {
        this.callback = callback;
        this.runnable = this::onPlayTimeout;
        this.pendingStartPositionMs = C.TIME_UNSET;
        this.playbackTimeoutMs = Constant.TIMEOUT_PLAY;
        this.engine = PlayerEngineFactory.create(decode, listener);
        this.effects = new PlayerEffectManager(() -> engine);
        this.danmakuConfig = DanmakuSetting.getConfig();
        this.danmakuEnabled = DanmakuSetting.isShow();
        this.player = engine.getPlayer();
        watchEngine();
    }

    public void release() {
        // Parse callbacks are posted back to the main thread.  Cancel the job
        // before releasing the engine so a late URL/error callback cannot call
        // setMediaItem() after player/engine have been nulled out.
        stopParse();
        health.finish();
        fallbackSelection.clear();
        App.removeCallbacks(runnable);
        if (player != null) player.removeListener(listener);
        if (engine != null) engine.release();
        engine = null;
        player = null;
    }

    public Player getPlayer() {
        return player;
    }

    private void setPlayer(Player player) {
        this.player = player;
        if (engine != null) watchEngine();
        callback.onPlayerRebuild(player);
    }

    private void watchEngine() {
        engine.setRenderFailureHandler(this::fallbackFromGpuNext);
        engine.setResponseFailureHandler(this::fallbackFromMpv);
    }

    public Tracks getCurrentTracks() {
        return player.getCurrentTracks();
    }

    public int getAudioChannelCount() {
        return engine == null ? Format.NO_VALUE : engine.getAudioChannelCount();
    }

    public List<MediaChapter> getCurrentMediaChapters() {
        return player.getCurrentMediaChapters();
    }

    public List<MediaEdition> getCurrentMediaEditions() {
        return player.getCurrentMediaEditions();
    }

    public MediaItem getCurrentMediaItem() {
        return player.getCurrentMediaItem();
    }

    public int getPlaybackState() {
        return player.getPlaybackState();
    }

    public boolean getPlayWhenReady() {
        return player.getPlayWhenReady();
    }

    public boolean isPlaying() {
        return player.isPlaying();
    }

    public boolean isReleased() {
        return player == null;
    }

    public String getUrl() {
        return spec != null ? spec.getUrl() : null;
    }

    public String getKey() {
        return spec != null ? spec.getKey() : null;
    }

    public List<Danmaku> getDanmakus() {
        return spec != null ? spec.getDanmakus() : List.of();
    }

    /** What plays, and holds its danmaku; null when nothing does. */
    @Nullable
    public PlaySpec getPlaySpec() {
        return spec;
    }

    private void notifyDanmakuSourceChanged() {
        callback.onDanmakuSourceChanged(getSelectedDanmakuUri());
    }

    public MediaMetadata getMetadata() {
        return spec != null ? spec.getMetadata() : null;
    }

    public String getMediaTitle() {
        MediaMetadata metadata = getMetadata();
        if (metadata == null) return "";
        CharSequence title = !TextUtils.isEmpty(metadata.displayTitle) ? metadata.displayTitle : metadata.title;
        if (TextUtils.isEmpty(title)) title = metadata.artist;
        return TextUtils.isEmpty(title) ? "" : title.toString();
    }

    public void setMetadata(@NonNull MediaMetadata metadata) {
        if (spec == null || metadata.equals(spec.getMetadata())) return;
        spec.setMetadata(metadata);
        if (TextUtils.isEmpty(spec.getUrl())) return;
        MediaItem current = player.getCurrentMediaItem();
        if (current != null) player.replaceMediaItem(player.getCurrentMediaItemIndex(), current.buildUpon().setMediaMetadata(metadata).build());
    }

    public Map<String, String> getHeaders() {
        return spec == null || spec.getHeaders() == null ? new HashMap<>() : spec.getHeaders();
    }

    public float getSpeed() {
        return player.getPlaybackParameters().speed;
    }

    public boolean isEmpty() {
        return spec == null || TextUtils.isEmpty(spec.getUrl());
    }

    public boolean hasPlaySpec() {
        return spec != null;
    }

    /** The address of the film in hand is still being looked for on a web page. */
    public boolean isParsing() {
        // A search that has failed for good leaves the film without an address as well, but nothing to wait for.
        return parseJob != null && spec != null && TextUtils.isEmpty(spec.getUrl());
    }

    /** Nothing starts by itself any more, and there is no film in hand. */
    public void dropPending() {
        reset();
        stop();
        clear();
    }

    public boolean canPreloadNext() {
        return canPreloadNext(false);
    }

    public boolean canPreloadNext(boolean shortDrama) {
        boolean enabled = shortDrama ? PreloadSetting.isEnabledForShortDrama() : PreloadSetting.isEnabled();
        boolean next = shortDrama ? PreloadSetting.isNextEpisodeEnabledForShortDrama() : PreloadSetting.isNextEpisodeEnabled();
        return enabled && next && engine != null && engine.getType() == PlayerEngine.Type.EXO;
    }

    public boolean isPortrait() {
        return getVideoHeight() > getVideoWidth();
    }

    public boolean isLandscape() {
        return getVideoWidth() > getVideoHeight();
    }

    public boolean isLive() {
        return player.getCurrentMediaItem() != null && player.isCurrentMediaItemLive();
    }

    public boolean isVod() {
        return player.getCurrentMediaItem() != null && !player.isCurrentMediaItemLive();
    }

    public boolean haveTrack(int type) {
        return TrackUtil.count(getCurrentTracks(), type) > 0;
    }

    public boolean haveEdition() {
        return !getCurrentMediaEditions().isEmpty();
    }

    public boolean haveChapter() {
        return !getCurrentMediaChapters().isEmpty();
    }

    public boolean haveDanmaku() {
        return spec != null && spec.getSelectedDanmaku() != null;
    }

    // 片头 is set in the first half and 片尾 in the second; the old 3/6/10-minute windows ignored OK
    // without a word anywhere else (user 2026-10-31: OK on 片头/片尾 did nothing).
    public boolean canSetOpening(long position, long duration) {
        return position > 0 && duration > 0 && position <= duration / 2;
    }

    public boolean canSetEnding(long position, long duration) {
        return position > 0 && duration > 0 && position >= duration / 2 && duration - position >= 1000;
    }

    public int getVideoWidth() {
        return videoSize == null ? 0 : videoSize.width;
    }

    public int getVideoHeight() {
        return videoSize == null ? 0 : videoSize.height;
    }

    public long getPosition() {
        return player.getCurrentPosition();
    }

    public String getSizeText() {
        return (getVideoWidth() == 0 && getVideoHeight() == 0) ? "" : getVideoWidth() + " x " + getVideoHeight();
    }

    public String getDecodeText() {
        return ResUtil.getStringArray(R.array.select_decode)[decode.of(engine.getType())];
    }

    /** key: of the page the button is on, whose film may not have started yet: what it will start with (DecodeChoice). */
    public String getDecodeText(String key) {
        return ResUtil.getStringArray(R.array.select_decode)[decode.of(engine.getType(), key)];
    }

    public boolean canSetAudioSetting() {
        return effects.canSetAudioSetting();
    }

    public AudioEffectBands getAudioSettingBands() {
        return effects.getAudioSettingBands();
    }

    public int getAudioSettingError() {
        return effects.getAudioSettingError();
    }

    public boolean canSetVideoSetting() {
        return effects.canSetVideoSetting();
    }

    public int getVideoSettingError() {
        return effects.getVideoSettingError();
    }

    public boolean supportsVideoSharpness() {
        return effects.supportsVideoSharpness();
    }

    public int getEngine() {
        return isMpvEngine() ? PlayerSetting.ENGINE_MPV : PlayerSetting.ENGINE_EXO;
    }

    public void setEngine(int targetEngine) {
        // A manual engine choice starts a new preference-owned decision.  The
        // automatic fallback itself never calls this method, so it cannot write
        // the user's persistent engine setting.
        fallbackSelection.onManualSelection(spec);
        softwareHevcFallbackSpec = null;
        PlayerSetting.putEngine(targetEngine);
        if (isEmpty()) return;
        if (PlayerEngineFactory.isMpvMissed(spec)) MpvHang.tell();
        if (PlayerEngineFactory.matches(engine, spec)) return;
        PlaybackSnapshot snapshot = PlaybackSnapshot.capture(player);
        startCurrent(snapshot.positionMs());
        snapshot.restore(player);
    }

    public String getPositionTime(long delta) {
        return Util.timeMs(Math.clamp(getPosition() + delta, 0, Math.max(0, getDuration())));
    }

    public long getDuration() {
        return player.getDuration();
    }

    public String getDurationTime() {
        return Util.timeMs(Math.max(0, getDuration()));
    }

    public void setSub(Sub sub) {
        if (sub == null || sub.isEmpty()) return;
        if (spec != null) spec.setSub(sub);
        if (engine.addSubtitle(sub)) play();
        else startCurrent();
    }

    public void setFormat(String format) {
        if (spec != null) spec.setFormat(format);
        startCurrent();
    }

    public void selectChapter(MediaChapter chapter) {
        player.selectChapter(chapter);
    }

    public void selectEdition(MediaEdition edition) {
        player.selectEdition(edition);
    }

    public void setDanmakuConfig(DanmakuConfig config) {
        danmakuConfig = config;
        callback.onDanmakuConfigChanged(danmakuConfig);
    }

    public void enableDanmaku(boolean enabled) {
        DanmakuSetting.putLoad(enabled);
        DanmakuSetting.putShow(enabled);
        setDanmakuEnabled(enabled);
        notifyDanmakuSourceChanged();
    }

    public void setDanmakuEnabled(boolean enabled) {
        if (danmakuEnabled == enabled) return;
        danmakuEnabled = enabled;
        callback.onDanmakuEnabledChanged(danmakuEnabled);
    }

    public void setSubtitleSettingStyle() {
        if (engine != null) engine.setSubtitleStyle();
    }

    public void sendDanmaku(String text) {
        callback.onDanmakuSent(text);
    }

    public float setSpeed(float speed) {
        if (!player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) return getSpeed();
        player.setPlaybackParameters(player.getPlaybackParameters().withSpeed(SpeedSetting.clamp(speed)));
        return getSpeed();
    }

    public float toggleSpeed() {
        return setSpeed(getSpeed() == 1 ? SpeedSetting.getLongPress() : 1);
    }

    public boolean supportsSkipSilence() {
        return effects.supportsSkipSilence();
    }

    public boolean isSkipSilence() {
        return effects.isSkipSilence();
    }

    public void setSkipSilenceEnabled(boolean enabled) {
        effects.setSkipSilenceEnabled(enabled);
    }

    public void setTrack(List<Track> tracks) {
        if (!tracks.isEmpty()) TrackUtil.setTrackSelection(player, tracks);
    }

    public void setVideoSetting(int preset) {
        effects.setVideoSetting(preset);
    }

    public void refreshVideoSetting() {
        effects.refreshVideoSetting();
    }

    public void previewVideoSetting(boolean original) {
        effects.previewVideoSetting(original);
    }

    public void setAudioSetting(int preset) {
        effects.setAudioSetting(preset);
    }

    public void refreshAudioSetting() {
        effects.refreshAudioSetting();
    }

    public void previewAudioSetting(boolean original) {
        effects.previewAudioSetting(original);
    }

    /** Whether the error just reported is worth one more try only (sourceRefused); read once per error. */
    public boolean takeSourceRefused() {
        boolean value = sourceRefused;
        sourceRefused = false;
        return value;
    }

    /** As takeSourceRefused, of an address refused by a server elsewhere that was asked only once. */
    public boolean takeAddressRefused() {
        boolean value = addressRefused;
        addressRefused = false;
        return value;
    }

    private boolean isMpvEngine() {
        return engine != null && engine.getType() == PlayerEngine.Type.MPV;
    }

    public void play() {
        player.play();
    }

    public void pause() {
        player.pause();
    }

    public void stop() {
        // A stop can be requested while the prepare timeout is still queued.
        // Remove it before stopping the engine so a stale timeout cannot report
        // an error for a player that was deliberately stopped (or for the next
        // item that is prepared immediately afterwards).
        App.removeCallbacks(runnable);
        started = false;
        health.finish();
        if (engine != null) engine.stop();
        stopParse();
    }

    public void clearMediaItems() {
        player.clearMediaItems();
    }

    public boolean isRepeatOne() {
        return player.getRepeatMode() == Player.REPEAT_MODE_ONE;
    }

    public void setRepeatOne(boolean repeat) {
        player.setRepeatMode(repeat ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
    }

    public void replay(long positionMs) {
        if (positionMs == C.TIME_UNSET) player.seekToDefaultPosition();
        else player.seekTo(positionMs);
        player.play();
    }

    public void seekTo(long time) {
        player.seekTo(time);
    }

    /** Whether seekTo is not lost now, as it is before the film is started, once it is stopped, and while MPV loads it. */
    public boolean isReadyToSeek() {
        return currentMediaMatchesSpec() && player.getPlaybackState() != Player.STATE_IDLE && engine.isReadyToSeek();
    }

    public long getTextOffsetMs() {
        return player.isCommandAvailable(Player.COMMAND_GET_TEXT_OFFSET) ? player.getTextOffsetMs() : 0;
    }

    public void setTextOffsetMs(long offsetMs) {
        if (player.isCommandAvailable(Player.COMMAND_SET_TEXT_OFFSET)) player.setTextOffsetMs(offsetMs);
    }

    public long getAudioOffsetMs() {
        return player.isCommandAvailable(Player.COMMAND_GET_AUDIO_OFFSET) ? player.getAudioOffsetMs() : 0;
    }

    public void setAudioOffsetMs(long offsetMs) {
        if (player.isCommandAvailable(Player.COMMAND_SET_AUDIO_OFFSET)) player.setAudioOffsetMs(offsetMs);
    }

    public void reset() {
        App.removeCallbacks(runnable);
        retry = 0;
    }

    public void clear() {
        App.removeCallbacks(runnable);
        started = false;
        spec = null;
        softwareHevcFallbackSpec = null;
        fallbackSelection.clear();
        observedSpec = null;
        resourceObservation = null;
    }

    public void observeCurrentPlayback(java.util.function.Consumer<Boolean> observer) {
        observedSpec = spec;
        resourceObservation = observer;
        if (currentMediaMatchesSpec() && player.getPlaybackState() == Player.STATE_READY) observeResource(true);
    }

    private boolean currentMediaMatchesSpec() {
        MediaItem item = player == null ? null : player.getCurrentMediaItem();
        return spec != null && item != null && item.localConfiguration != null && item.localConfiguration.tag == spec;
    }

    private void observeResource(boolean ready) {
        if (spec != null && spec == observedSpec && resourceObservation != null) resourceObservation.accept(ready);
    }

    public boolean preload(PlaySpec spec, long startPositionMs) {
        return preload(spec, startPositionMs, false);
    }

    public boolean preload(PlaySpec spec, long startPositionMs, boolean shortDrama) {
        if (!canPreloadNext(shortDrama) || spec == null || !PlayerEngineFactory.matches(engine, spec)) return false;
        preloadedSpec = spec.checkUa();
        pendingPreload = new PendingPreload(preloadedSpec, Math.max(0, startPositionMs));
        startPreloadIfReady();
        return true;
    }

    public void clearPreload() {
        preloadedSpec = null;
        pendingPreload = null;
        if (engine != null) engine.clearPreload();
    }

    public void resetTrack() {
        TrackUtil.reset(player);
    }

    /** key: of the page the button is on (DecodeChoice). */
    public void toggleDecode(String key) {
        decode.toggle(engine.getType(), key);
        applyDecode();
    }

    /** The source gave the title in hand another id: its film stays the page's, and what was pressed for it holds. */
    public void renameTitle(String from, String to) {
        followTitle(from, to);
        if (spec != null && from.equals(spec.getKey())) spec.setKey(to);
    }

    /** The title in hand goes on under another key, with another film (DecodeChoice). */
    public void followTitle(String from, String to) {
        decode.follow(from, to);
    }

    private void handleDecodeError(PlaybackException e) {
        if (++retry > 1) {
            if (currentMediaMatchesSpec() && player.getPlayerError() == e) observeResource(false);
            callback.onError(engine.getErrorMessage(e));
        }
        else retryDecode();
    }

    private void retryDecode() {
        decode.onDecoderFailed(engine.getType());
        applyDecode();
        PlaybackSnapshot snapshot = PlaybackSnapshot.capture(player);
        startCurrent(snapshot.positionMs());
        snapshot.restore(player);
    }

    private void applyDecode() {
        engine.setDecode(decode.of(engine.getType()));
        callback.onDecodeChanged();
    }

    private void onPlayTimeout() {
        // The timeout runnable is shared by successive preparations.  A parse
        // or navigation request can replace spec before the old runnable is
        // dequeued; in that case the old player must not surface a timeout for
        // the new request.
        if (!currentMediaMatchesSpec()) return;
        DiagnosticLog.write(App.get(), "playback_gave_up", "reason=limit ms=" + playbackTimeoutMs);
        observeResource(false);
        callback.onError(ResUtil.getString(R.string.error_play_timeout));
        stop();
    }

    private void ensureEngine(PlaySpec spec) {
        // Keep the temporary fallback across subtitle/format restarts of the
        // same resource even when the persisted preference remains EXO.
        if (softwareHevcFallbackSpec == spec && isMpvEngine() && MpvPlayerEngine.isResponding()) return;
        if (PlayerEngineFactory.matches(engine, spec)) return;
        PlayerEngine old = engine;
        Player oldPlayer = player;
        // Engine construction can touch native MPV state.  Availability is
        // probed before this method, but a concurrent native unload or a bad
        // device driver can still make the constructor throw.  Keep the
        // current engine usable in that case instead of leaving it detached
        // from callbacks (or crashing the service).
        oldPlayer.removeListener(listener);
        PlayerEngine replacement;
        try {
            replacement = PlayerEngineFactory.create(decode, spec, listener);
        } catch (Throwable error) {
            oldPlayer.addListener(listener);
            DiagnosticLog.write(App.get(), "playback_engine_create_failed",
                    "target=" + (PlayerSetting.isMpv() ? "mpv" : "exo")
                            + " error=" + error.getClass().getSimpleName());
            return;
        }
        engine = replacement;
        setPlayer(replacement.getPlayer());
        old.release();
    }

    public void browse(PlaySpec spec, long startPositionMs) {
        reset();
        clear();
        stopParse();
        start(spec, Constant.TIMEOUT_PLAY, startPositionMs);
    }

    public void start(PlaySpec spec, long timeout) {
        start(spec, timeout, C.TIME_UNSET);
    }

    public void start(PlaySpec spec, long timeout, long startPositionMs) {
        // Keep the exact tag used to prepare the next source. Rebuilding PlaySpec
        // otherwise defeats MediaItem.equals and discards the buffered episode.
        if (preloadedSpec != null && spec != null
                && MediaItemFactory.matchesPreload(preloadedSpec, spec.checkUa())) spec = preloadedSpec;
        preloadedSpec = null;
        // Left over from a page that does not ask for them (live TV).
        sourceRefused = addressRefused = false;
        if (this.spec != spec) softwareHevcFallbackSpec = null;
        this.spec = spec;
        fallbackSelection.onPlaybackStarted(spec);
        setMediaItem(timeout, startPositionMs);
    }

    /**
     * MPV's gpu-next output keeps failing while the sound plays on (black picture). Continue the same play address
     * at the same position on MPV without gpu-next, for the rest of this player session; the setting is not
     * changed, so the next session tries gpu-next again (user 2026-11-23).
     */
    private void fallbackFromGpuNext() {
        if (spec == null || engine == null || !engine.usesGpuNext() || !currentMediaMatchesSpec()) return;
        PlayerEngine replacement;
        try {
            replacement = PlayerEngineFactory.createMpvWithoutGpuNext(decode, listener);
        } catch (Throwable ignored) {
            DiagnosticLog.write(App.get(), "playback_engine_fallback", "from=gpu-next to=gpu reason=render_failed result=create_failed");
            return;
        }
        boolean switched = playOnWith(replacement, PlaybackSnapshot.capture(player));
        if (switched) Notify.show(R.string.player_gpu_next_fallback);
        DiagnosticLog.write(App.get(), "playback_engine_fallback", "from=gpu-next to=gpu reason=render_failed result=" + (switched ? "switched" : "start_failed"));
    }

    /**
     * MPV has left something undone for seconds: something in it hangs, and nobody knows for how long (two TVs, 2026-12).
     * The film goes on with Exo from where MPV had come to, and the next ones start there until MPV answers again; the
     * setting is not changed (user 2026-12-24).
     */
    private void fallbackFromMpv(String waitingFor, long positionMs) {
        MpvHang.log(waitingFor);
        // Nothing to go on with once the film has been stopped, has ended or has failed: the next one starts with Exo.
        if (!started || !currentMediaMatchesSpec() || player.getPlaybackState() == Player.STATE_ENDED || player.getPlayerError() != null) return;
        PlayerEngine replacement;
        try {
            replacement = PlayerEngineFactory.create(decode, PlayerEngine.Type.EXO, listener);
        } catch (Throwable ignored) {
            DiagnosticLog.write(App.get(), "playback_engine_fallback", "from=mpv to=exo reason=not_responding result=create_failed");
            return;
        }
        // A live channel, and a film MPV has not begun yet, start where they start by themselves.
        long startPositionMs = positionMs == 0 || player.isCurrentMediaItemLive() ? C.TIME_UNSET : positionMs;
        boolean switched = playOnWith(replacement, PlaybackSnapshot.capture(player).at(startPositionMs));
        if (switched) MpvHang.tellOnce();
        DiagnosticLog.write(App.get(), "playback_engine_fallback", "from=mpv to=exo reason=not_responding result=" + (switched ? "switched" : "start_failed"));
    }

    /**
     * Goes on with the current film on another engine, which starts a session of its own: neither a preload request nor
     * the track choices already made carry over. The engine before is kept when that fails.
     */
    private boolean playOnWith(PlayerEngine replacement, PlaybackSnapshot snapshot) {
        PlayerEngine oldEngine = engine;
        Player oldPlayer = player;
        oldPlayer.removeListener(listener);
        pendingPreload = null;
        trackSelection.reset();
        engine = replacement;
        setPlayer(replacement.getPlayer());
        try {
            replacement.start(spec, snapshot.positionMs());
            snapshot.restore(player);
            oldEngine.release();
            notifyDanmakuSourceChanged();
            App.post(runnable, playbackTimeoutMs);
            callback.onPrepare();
            callback.onDecodeChanged();
            return true;
        } catch (Throwable ignored) {
            replacement.release();
            engine = oldEngine;
            oldPlayer.addListener(listener);
            setPlayer(oldPlayer);
            return false;
        }
    }

    private boolean trySoftwareHevcFallback() {
        if (spec == null || engine == null || engine.getType() != PlayerEngine.Type.EXO) return false;
        // Asked for, by the button or by 视频软解: MPV would go back to the hardware decoder that was to be left alone.
        if (decode.of(PlayerEngine.Type.EXO) == PlayerEngine.SOFT) return false;
        // A previous player's READY event can arrive while a new quality is
        // still parsing. Its decoder observation belongs to that old media.
        if (!currentMediaMatchesSpec() || TextUtils.isEmpty(spec.getUrl())
                || spec.getUrl().trim().isEmpty() || !fallbackSelection.allows(spec)) return false;
        if (softwareHevcFallbackSpec == spec || !engine.isSoftware4kHevc()) return false;
        // Check the host ABI before probing/loading the optional native MPV
        // runtime.  On x86/Houdini the ARM binary can appear loadable but is
        // unsafe for the shader path; avoid touching it at all on that host.
        if (!SoftwareHevcFallback.isArmRuntime(Build.SUPPORTED_ABIS)) return false;
        if (!SoftwareHevcFallback.isAllowed(MpvPlayerEngine.isAvailable() && MpvPlayerEngine.isResponding(), spec.getDrm() != null,
                UrlUtil.scheme(spec.getUrl()))) return false;

        // Mark before creating the replacement.  A failed replacement must not
        // loop back into Exo on the next READY callback.
        softwareHevcFallbackSpec = spec;
        PlayerEngine replacement;
        try {
            replacement = PlayerEngineFactory.create(decode, PlayerEngine.Type.MPV, listener);
        } catch (Throwable ignored) {
            // A construction failure leaves the original Exo session alive;
            // allow a later READY/error cycle to retry once MPV becomes usable.
            softwareHevcFallbackSpec = null;
            DiagnosticLog.write(App.get(), "playback_engine_fallback", "target=mpv result=create_failed");
            return false;
        }

        if (playOnWith(replacement, PlaybackSnapshot.capture(player))) {
            DiagnosticLog.write(App.get(), "playback_engine_fallback", "from=exo to=mpv reason=software_hevc_4k result=switched");
            return true;
        }
        // Do not permanently blacklist the resource when MPV failed before
        // it produced a usable player.  The next explicit retry may succeed.
        softwareHevcFallbackSpec = null;
        DiagnosticLog.write(App.get(), "playback_engine_fallback", "target=mpv result=start_failed");
        return false;
    }

    public void parse(String key, Result result, boolean useParse, MediaMetadata metadata) {
        parse(key, result, useParse, metadata, C.TIME_UNSET, false);
    }

    public void parse(String key, Result result, boolean useParse, MediaMetadata metadata, long startPositionMs, boolean refusalFinal) {
        stopParse();
        parseStartedAt = android.os.SystemClock.elapsedRealtime();
        pendingStartPositionMs = startPositionMs;
        PlaySpec requested = PlaySpec.fromParse(result, key, metadata).setRefusalFinal(refusalFinal);
        // A parse request always owns a new PlaySpec.  Drop the previous
        // temporary HEVC fallback marker here as well as in start(), otherwise
        // a long lived manager could retain an old media graph until the next
        // successful parsed URL arrives.
        if (spec != requested) softwareHevcFallbackSpec = null;
        spec = requested;
        fallbackSelection.onPlaybackStarted(spec);
        parseJob = ParseJob.create(new ParseCallback() {
            @Override public void onParseSuccess(Map<String, String> headers, String url, String from) {
                if (spec == requested) PlayerManager.this.onParseSuccess(headers, url, from);
            }
            @Override public void onParseError() {
                if (spec == requested) PlayerManager.this.onParseError();
            }
        }).start(result, useParse);
    }

    private void stopParse() {
        if (parseJob != null) parseJob.stop();
        parseJob = null;
        pendingStartPositionMs = C.TIME_UNSET;
    }

    private void setMediaItem(long timeout, long startPositionMs) {
        if (spec == null || spec.getUrl() == null || spec.getUrl().trim().isEmpty()) {
            // A parse-backed PlaySpec intentionally has no URL until the parse
            // callback arrives.  Do not arm a timeout or leave a timeout from a
            // previous item alive while it is waiting.
            App.removeCallbacks(runnable);
            return;
        }
        // App.post() de-duplicates this exact runnable, but removing it here
        // makes the ownership explicit and also covers a previous preparation
        // that was stopped before this method was reached.
        App.removeCallbacks(runnable);
        playbackTimeoutMs = timeout;
        health.start(spec);
        decode.onStart(spec.getKey());
        ensureEngine(spec.checkUa());
        // MPV has its own already: no order goes to it that changes nothing.
        if (engine.getType() == PlayerEngine.Type.EXO) applyDecode();
        else callback.onDecodeChanged();
        pendingPreload = null;
        trackSelection.reset();
        engine.start(spec, startPositionMs);
        started = true;
        notifyDanmakuSourceChanged();
        App.post(runnable, timeout);
        callback.onPrepare();
        if (isMpvEngine()) MpvHang.over();
        else if (PlayerEngineFactory.isMpvMissed(spec)) MpvHang.onFilmLeftToExo();
    }

    private void startCurrent() {
        startCurrent(getPosition());
    }

    private void startCurrent(long startPositionMs) {
        setMediaItem(Constant.TIMEOUT_PLAY, startPositionMs);
    }

    private void startPreloadIfReady() {
        PendingPreload preload = pendingPreload;
        if (preload == null || player.getPlaybackState() != Player.STATE_READY) return;
        pendingPreload = null;
        engine.preload(preload.spec(), preload.startPositionMs());
    }

    @Nullable
    public Uri getSelectedDanmakuUri() {
        if (!DanmakuSetting.isLoad()) return null;
        Danmaku item = spec != null ? spec.getSelectedDanmaku() : null;
        return item == null ? null : item.getUri();
    }

    /** By hand: nothing that arrives by itself takes its place. */
    public void pickDanmaku(Danmaku item) {
        if (spec != null) syncDanmaku(spec, spec.pickDanmaku(item));
    }

    public void toggleDanmaku(Danmaku item) {
        if (spec == null) return;
        spec.toggleDanmaku(item);
        notifyDanmakuSourceChanged();
    }

    /**
     * What this play's danmaku is has changed; one that is no longer playing changes nothing on screen. anew: the
     * same address is loaded again, which by itself would count as loaded.
     */
    public void syncDanmaku(PlaySpec changed, boolean anew) {
        if (changed == null || changed != spec) return;
        if (anew) callback.onDanmakuSourceChanged(null);
        notifyDanmakuSourceChanged();
    }

    /**
     * The danmaku being shown came back empty or failed for good: this play's next one is shown. False when there is
     * none, and for one picked by hand.
     */
    public boolean replaceEmptyDanmaku(Uri uri) {
        if (spec == null || uri == null || !uri.equals(getSelectedDanmakuUri())) return false;
        if (!spec.replaceEmptyDanmaku()) return false;
        notifyDanmakuSourceChanged();
        return true;
    }

    /** source, api or push, for the log; "-" when nothing is selected. */
    public String getSelectedDanmakuOrigin() {
        Danmaku item = spec != null ? spec.getSelectedDanmaku() : null;
        return item == null ? "-" : item.getOrigin();
    }

    @Override
    public void onParseSuccess(Map<String, String> headers, String url, String from) {
        if (TextUtils.isEmpty(url) || UrlUtil.scheme(url).isEmpty()) {
            onParseError();
            return;
        }
        if (!TextUtils.isEmpty(from)) Notify.show(ResUtil.getString(R.string.parse_from, from));
        if (headers != null) headers.remove(HttpHeaders.RANGE);
        if (spec != null) spec.setHeaders(headers);
        if (spec != null) spec.setUrl(url);
        startCurrent(pendingStartPositionMs);
        pendingStartPositionMs = C.TIME_UNSET;
    }

    @Override
    public void onParseError() {
        App.removeCallbacks(runnable);
        pendingStartPositionMs = C.TIME_UNSET;
        long waited = android.os.SystemClock.elapsedRealtime() - parseStartedAt;
        sourceRefused = waited >= Constant.TIMEOUT_PARSE_WEB;
        addressRefused = false;
        DiagnosticLog.write(App.get(), "playback_gave_up", "reason=parse ms=" + waited);
        observeResource(false);
        callback.onError(ResUtil.getString(R.string.error_play_parse));
    }

    public interface Callback {

        void onPrepare();

        void onTracksChanged();

        void onDecodeChanged();

        void onMediaOptionsChanged();

        void onError(String msg);

        void onPlayerRebuild(Player newPlayer);

        void onDanmakuSourceChanged(Uri uri);

        void onDanmakuConfigChanged(DanmakuConfig config);

        void onDanmakuEnabledChanged(boolean enabled);

        void onDanmakuSent(String text);
    }

    private record PendingPreload(PlaySpec spec, long startPositionMs) {
    }

    private record PlaybackSnapshot(long positionMs, boolean playWhenReady, PlaybackParameters playbackParameters, int repeatMode, float volume, long audioOffsetMs, long textOffsetMs) {

        private static PlaybackSnapshot capture(Player player) {
            float volume = player.isCommandAvailable(Player.COMMAND_GET_VOLUME) ? player.getVolume() : Float.NaN;
            long audioOffsetMs = player.isCommandAvailable(Player.COMMAND_GET_AUDIO_OFFSET) ? player.getAudioOffsetMs() : C.TIME_UNSET;
            long textOffsetMs = player.isCommandAvailable(Player.COMMAND_GET_TEXT_OFFSET) ? player.getTextOffsetMs() : C.TIME_UNSET;
            return new PlaybackSnapshot(player.getCurrentPosition(), player.getPlayWhenReady(), player.getPlaybackParameters(), player.getRepeatMode(), volume, audioOffsetMs, textOffsetMs);
        }

        private PlaybackSnapshot at(long positionMs) {
            return new PlaybackSnapshot(positionMs, playWhenReady, playbackParameters, repeatMode, volume, audioOffsetMs, textOffsetMs);
        }

        private void restore(Player player) {
            if (player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) player.setPlaybackParameters(playbackParameters);
            if (player.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE)) player.setRepeatMode(repeatMode);
            if (!Float.isNaN(volume) && player.isCommandAvailable(Player.COMMAND_SET_VOLUME)) player.setVolume(volume);
            if (audioOffsetMs != C.TIME_UNSET && player.isCommandAvailable(Player.COMMAND_SET_AUDIO_OFFSET)) player.setAudioOffsetMs(audioOffsetMs);
            if (textOffsetMs != C.TIME_UNSET && player.isCommandAvailable(Player.COMMAND_SET_TEXT_OFFSET)) player.setTextOffsetMs(textOffsetMs);
            if (player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) player.setPlayWhenReady(playWhenReady);
        }
    }

    private final Player.Listener listener = new Player.Listener() {

        @Override public void onPlayWhenReadyChanged(boolean ready, int reason) {
            if (currentMediaMatchesSpec()) health.playWhenReady(ready);
        }
        @Override public void onPositionDiscontinuity(@NonNull Player.PositionInfo oldPosition, @NonNull Player.PositionInfo newPosition, int reason) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && currentMediaMatchesSpec()) health.seek();
        }

        @Override
        public void onPlaybackStateChanged(int state) {
            // A replaced player's callbacks can arrive after parse/start has
            // installed a different PlaySpec. Ignore the complete state event
            // so stale READY/BUFFERING/ENDED transitions cannot contaminate
            // health timing or consume the replacement timeout/preload.
            if (!currentMediaMatchesSpec()) return;
            health.state(state);
            DiagnosticLog.write(App.get(), "playback_state", String.valueOf(state));
            // Only the current media may consume its prepare timeout. A stale
            // READY/ENDED callback otherwise removes the timeout just armed for
            // the replacement request and leaves it without failure recovery.
            if ((state == Player.STATE_READY || state == Player.STATE_ENDED)
                    && currentMediaMatchesSpec()) App.removeCallbacks(runnable);
            if (state == Player.STATE_READY && trySoftwareHevcFallback()) return;
            if (state == Player.STATE_READY) {
                spec.setRefusalFinal(false);
                startPreloadIfReady();
                observeResource(true);
            }
        }

        @Override
        public void onVideoSizeChanged(@NonNull VideoSize size) {
            if (!currentMediaMatchesSpec()) return;
            videoSize = size;
        }

        @Override
        public void onTracksChanged(@NonNull Tracks tracks) {
            if (!currentMediaMatchesSpec()) return;
            if (tracks.isEmpty()) return;
            trackSelection.apply(player, () -> Track.find(getKey()));
            callback.onTracksChanged();
            int text = TrackUtil.count(tracks, C.TRACK_TYPE_TEXT);
            if (text > 0) DiagnosticLog.write(App.get(), "playback_text_tracks", "count=" + text + " selected=" + tracks.isTypeSelected(C.TRACK_TYPE_TEXT));
        }

        @Override
        public void onMediaChaptersChanged(@NonNull List<MediaChapter> chapters) {
            if (currentMediaMatchesSpec()) callback.onMediaOptionsChanged();
        }

        @Override
        public void onMediaEditionsChanged(@NonNull List<MediaEdition> editions) {
            if (currentMediaMatchesSpec()) callback.onMediaOptionsChanged();
        }

        @Override
        public void onPlayerError(@NonNull PlaybackException e) {
            // Exo can dispatch an error from a media item that was replaced
            // while its asynchronous prepare/error callback was in flight.
            // Once the current item's tag no longer points at this PlaySpec,
            // the event belongs to the superseded request and must not trigger
            // decode retries, format changes, or an error for the new item.
            if (spec == null || engine == null || !currentMediaMatchesSpec()
                    || player.getPlayerError() != e) return;
            com.fongmi.android.tv.player.exo.SourceRefusal refusal = com.fongmi.android.tv.player.exo.SourceRefusal.of(e);
            sourceRefused = refusal != null;
            addressRefused = spec.isRefusalFinal() && com.fongmi.android.tv.player.exo.ExoUtil.isAddressRefused(e);
            DiagnosticLog.write(App.get(), "playback_error", e.getErrorCodeName() + " engine=" + (engine instanceof com.fongmi.android.tv.player.exo.ExoPlayerEngine ? "exo" : "mpv") + (refusal == null ? "" : " " + refusal.log()));
            PlayerEngine.ErrorAction action = engine.handleError(e);
            // Ending the session here left a live stream that carried on with no session in the log (TCL, 2026-11-10).
            if (action == PlayerEngine.ErrorAction.RECOVERED) health.recovered(e.getErrorCodeName());
            else health.error(e.getErrorCodeName());
            if (action != PlayerEngine.ErrorAction.RECOVERED) App.removeCallbacks(runnable);
            switch (action) {
                case DECODE -> handleDecodeError(e);
                case RECOVERED -> notifyDanmakuSourceChanged();
                case FATAL -> {
                    // A queued old error cannot affect a newly prepared media item.
                    if (currentMediaMatchesSpec() && player.getPlayerError() == e) observeResource(false);
                    callback.onError(engine.getErrorMessage(e));
                }
            }
        }
    };
}
