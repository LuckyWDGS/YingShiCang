package com.fongmi.android.tv.player.mpv;

import androidx.annotation.NonNull;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.mpvplayer.MpvPlayer;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.player.effect.PlayerEffect;
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.player.media.MediaItemFactory;
import com.fongmi.android.tv.player.media.PlaySpec;

import is.xyz.mpv.MPVLib;

public class MpvPlayerEngine implements PlayerEngine, Player.Listener, MPVLib.LogObserver {

    private final MpvErrorMessageProvider provider;
    private final MpvPlayerEffect effect;
    private final MpvPlayer player;
    private final MpvHlsRecovery hlsRecovery = new MpvHlsRecovery();
    private final GpuNextFailureDetector renderFailures = new GpuNextFailureDetector();
    private final boolean gpuNext;
    private volatile Runnable renderFailureHandler;
    private PlaySpec spec;

    public MpvPlayerEngine(int decode, Player.Listener listener, boolean gpuNext) {
        this.gpuNext = gpuNext;
        this.player = MpvUtil.buildPlayer(decode, listener, gpuNext);
        this.provider = new MpvErrorMessageProvider();
        this.effect = new MpvPlayerEffect(player);
        this.player.setAudioOutputListener(effect::applyAudioEffect);
        this.player.setVideoOutputListener(effect::applyVideoEffect);
        this.player.addListener(this);
        // MPV's log is global. Every engine listens for FFmpeg refusing an HLS playlist; only one drawing with
        // gpu-next looks for frame failures.
        MPVLib.addLogObserver(this);
        MpvHang.listen();
    }

    @Override
    public boolean usesGpuNext() {
        return gpuNext;
    }

    @Override
    public void setRenderFailureHandler(Runnable handler) {
        this.renderFailureHandler = handler;
    }

    @Override
    public void setResponseFailureHandler(ResponseFailureHandler handler) {
        player.setResponseListener(handler == null ? null : handler::onNotResponding);
    }

    /** MPV's log thread. */
    @Override
    public void logMessage(String prefix, int level, String text) {
        if (hlsRecovery.onLog(level, text)) return;
        if (!gpuNext || !renderFailures.onLog(prefix, level, text, System.currentTimeMillis())) return;
        Runnable handler = renderFailureHandler;
        if (handler != null) App.post(handler);
    }

    public static boolean isAvailable() {
        return MpvUtil.isAvailable();
    }

    /** Whether MPV can be given a film. There is one MPV for the whole app, and a film left long ago can still hang in it. */
    public static boolean isResponding() {
        return MpvPlayer.isResponding();
    }

    @Override
    public Type getType() {
        return Type.MPV;
    }

    @Override
    public Player getPlayer() {
        return player;
    }

    @Override
    public int getAudioChannelCount() {
        return player.getAudioChannelCount();
    }

    @Override
    public PlayerEffect getEffect() {
        return effect;
    }

    /**
     * MPV's player forgets a seek that comes before the file is loaded, which is when its tracks are known. A moment later it
     * hears whether the file can be sought at all; until then it takes any file of known length for one, and a seek that MPV
     * then refuses ends the film or leaves it loading. A file that has ended is loaded again at the place.
     */
    @Override
    public boolean isReadyToSeek() {
        if (player.getPlaybackState() == Player.STATE_ENDED) return true;
        if (player.getCurrentTracks().isEmpty()) return false;
        return player.isCurrentMediaItemLive() || player.isSeekableKnown();
    }

    @Override
    public void release() {
        MPVLib.removeLogObserver(this);
        renderFailureHandler = null;
        player.removeListener(this);
        player.setAudioOutputListener(null);
        player.setVideoOutputListener(null);
        player.setResponseListener(null);
        player.release();
    }

    @Override
    public void setSubtitleStyle() {
        MpvUtil.setSubtitleStyle(player);
    }

    @Override
    public boolean addSubtitle(Sub sub) {
        if (sub == null || sub.isEmpty() || player.getCurrentMediaItem() == null) return false;
        if (player.getPlaybackState() == Player.STATE_IDLE || player.getPlaybackState() == Player.STATE_ENDED) return false;
        player.addSubtitle(MediaItemFactory.buildSubConfig(sub));
        return true;
    }

    @Override
    public void setDecode(int decode) {
        player.setDecode(decode);
    }

    @Override
    public void onTracksChanged(@NonNull Tracks tracks) {
        effect.applyVideoEffect();
    }

    @Override
    public void start(PlaySpec spec, long startPositionMs) {
        this.spec = spec;
        hlsRecovery.reset();
        renderFailures.reset();
        startInternal(startPositionMs);
    }

    private void startInternal(long startPositionMs) {
        effect.applyVideoEffect();
        effect.clearAudioEffect();
        player.setMediaItem(MediaItemFactory.from(spec), startPositionMs);
        prepareAndPlay();
    }

    private void prepareAndPlay() {
        player.prepare();
        player.play();
    }

    @Override
    public void stop() {
        player.stop();
    }

    @Override
    public String getErrorMessage(PlaybackException e) {
        return provider.get(e);
    }

    @Override
    public ErrorAction handleError(PlaybackException e) {
        return switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED, PlaybackException.ERROR_CODE_DECODING_FAILED -> ErrorAction.DECODE;
            case PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> retryHls();
            // MPV can also end such a file as an unknown format; without FFmpeg's word that stays an error.
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> hlsRecovery.refused() ? retryHls() : ErrorAction.FATAL;
            default -> ErrorAction.FATAL;
        };
    }

    private ErrorAction retryHls() {
        if (spec == null || !hlsRecovery.allow(spec.getFormat(), spec.getUrl())) return ErrorAction.FATAL;
        DiagnosticLog.write(App.get(), "mpv_hls_retry", "why=" + (hlsRecovery.refused() ? "probe_refused" : "declared"));
        spec.setFormat(MimeTypes.APPLICATION_M3U8);
        boolean wanted = player.getPlayWhenReady();
        startInternal(player.getCurrentPosition());
        if (!wanted) player.pause();
        return ErrorAction.RECOVERED;
    }
}
