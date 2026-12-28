package com.fongmi.android.tv.playback.live;

import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.bean.Channel;
import com.fongmi.android.tv.bean.Epg;
import com.fongmi.android.tv.bean.EpgData;
import com.fongmi.android.tv.bean.Group;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.playback.PlaybackResult;
import com.fongmi.android.tv.player.media.MediaItemFactory;
import com.fongmi.android.tv.setting.LiveSetting;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.ArrayList;
import java.util.List;

public class LivePlaybackController {

    private final LivePlaybackHost host;
    private final LiveDataSource dataSource;
    private final LivePlaybackState state;
    // Lines tried automatically since the last channel selection, manual switch or successful start.
    private int failedLines;
    // Streams of this channel line that ended as soon as they started; such a stream is reopened after a pause.
    private final LiveEndBackoff endBackoff = new LiveEndBackoff();
    private final Runnable reopenAfterEnd = this::reopenAfterEnd;
    // Whether the stream waiting to be reopened was live when it ended (else the next channel is opened).
    private boolean reopenLive;

    public LivePlaybackController(LivePlaybackHost host, LiveDataSource dataSource, LivePlaybackState state) {
        this.host = host;
        this.dataSource = dataSource;
        this.state = state;
    }

    public void reset() {
        cancelReopen();
        endBackoff.reset();
        state.reset();
    }

    /** The page is going away: a reopen still waiting is dropped. */
    public void release() {
        cancelReopen();
    }

    public void selectGroup(Group group) {
        state.setGroup(group);
        host.renderGroupSelection(group);
        host.renderGroupChannels(group);
    }

    public void selectChannel(Channel channel) {
        if (channel == null) return;
        LivePlayRequest activeRequest = state.getActiveRequest();
        boolean restore = activeRequest != null && activeRequest.matches(channel);
        if (!restore) {
            failedLines = 0;
            endBackoff.reset();
        }
        state.setChannel(channel);
        host.renderChannelSelection(channel);
        if (restore) restorePlaybackIfNeeded();
        else {
            state.clearPlayback();
            requestLive();
        }
    }

    public boolean selectEpg(EpgData data) {
        return selectEpg(data, C.TIME_UNSET);
    }

    public boolean selectEpg(EpgData data, long startPositionMs) {
        Channel channel = state.getChannel();
        if (channel == null || data == null) return false;
        if (data.isSelected()) return requestCatchup(data, startPositionMs);
        if (!channel.canCatchup()) return false;
        host.showCatchupReady(data);
        host.renderEpgSelection(data);
        return requestCatchup(data, C.TIME_UNSET);
    }

    /** Whether a programme that is over was asked for last: told from the request, as the player may call a recording live. */
    public boolean isWatchingPast() {
        LivePlayRequest request = state.getLastRequest();
        return request != null && request.matches(state.getChannel()) && request.isPast();
    }

    /** From a past programme to what the channel has on air now. */
    public void returnToLive() {
        Channel channel = state.getChannel();
        if (channel == null) return;
        failedLines = 0;
        endBackoff.reset();
        EpgData data = getCurrentEpgData(channel);
        if (data != null) host.renderEpgSelection(data);
        requestLive();
    }

    public void onPlaybackResult(PlaybackResult<LivePlayRequest> playback) {
        if (playback == null || cannotApply(playback)) return;
        applyPlaybackResult(playback.result(), playback.request());
    }

    private void applyPlaybackResult(Result result, LivePlayRequest request) {
        String realUrl = result.getRealUrl();
        if (result.hasMsg() || TextUtils.isEmpty(realUrl)) failPlayback(result.getMsg());
        else startResolvedPlayback(result, request, realUrl);
    }

    private void startResolvedPlayback(Result result, LivePlayRequest request, String realUrl) {
        long position = result.hasPosition() ? result.getPosition() : request.getPosition();
        state.setPlayingRequest(request, realUrl);
        endBackoff.started(host.elapsedRealtime());
        host.startPlayback(result, position, publishPlaybackMetadata(getEpgData(request)));
    }

    private void failPlayback(String msg) {
        state.clearPendingRequest();
        playbackError(msg);
    }

    public void playbackError(String msg) {
        host.resetPlaybackForError(msg);
        fallbackAfterError();
    }

    public void playbackReady() {
        failedLines = 0;
        endBackoff.ready(host.elapsedRealtime());
        LivePlayRequest request = state.getPlayingRequest();
        if (request != null && request.matches(state.getChannel())) state.getTrail().played(state.getChannel());
    }

    public void playbackEnded() {
        boolean live = host.isPlayerLive();
        long pause = endBackoff.ended(host.elapsedRealtime());
        if (pause == 0) {
            continueAfterEnd(live);
            return;
        }
        boolean gaveUp = pause == LiveEndBackoff.GIVE_UP;
        DiagnosticLog.write(App.get(), "live_ended_early", "n=" + (gaveUp ? LiveEndBackoff.RETRIES + 1 : endBackoff.quickEnds()) + (gaveUp ? " gaveUp=true" : " pauseMs=" + pause) + " live=" + live);
        if (gaveUp) {
            playbackError(ResUtil.getString(R.string.error_play_ended_early));
        } else {
            reopenLive = live;
            host.postDelayed(reopenAfterEnd, pause);
        }
    }

    private void reopenAfterEnd() {
        if (state.getChannel() != null && host.isPlaybackServiceReady()) continueAfterEnd(reopenLive);
    }

    private void continueAfterEnd(boolean live) {
        if (live) {
            playNextProgram();
            return;
        }
        Channel ended = state.getChannel();
        nextChannel();
        // Passed on by itself, the user did not leave it: 上个频道 does not lead back to it. The only channel there is stays.
        if (state.getChannel() != ended) state.getTrail().passed(ended);
    }

    private void cancelReopen() {
        host.removeCallbacks(reopenAfterEnd);
    }

    public void onEpgChanged(EpgData data) {
        if (state.getChannel() != null) publishPlaybackMetadata(data);
    }

    public void refresh() {
        Channel channel = state.getChannel();
        if (channel == null) return;
        LivePlayRequest request = state.getActiveRequest();
        if (request != null && request.isCatchup() && request.matches(channel)) {
            long startPositionMs = host.hasPlaybackSession() ? host.getPlayerPosition() : request.getPosition();
            requestPlayback(LivePlayRequest.catchup(channel, request.getCatchupData(), startPositionMs), true);
        } else {
            requestLive();
        }
    }

    public void onPlaybackServiceReady() {
        host.restorePlaybackKey(state.getPlaybackKey());
        syncPlaybackMetadata();
        if (restorePlaybackIfNeeded()) return;
        if (state.getChannel() != null && state.getActiveRequest() == null) requestLive();
    }

    private void syncPlaybackMetadata() {
        MediaMetadata metadata = state.getPlaybackMetadata();
        if (metadata != null) host.renderPlaybackMetadata(metadata);
    }

    private boolean restorePlaybackIfNeeded() {
        LivePlayRequest request = state.getPlayingRequest();
        if (request == null || !request.matches(state.getChannel()) || host.hasPlaybackSession()) return false;
        refresh();
        return true;
    }

    public void prevChannel() {
        moveChannel(-1);
    }

    public void nextChannel() {
        moveChannel(1);
    }

    /** 上个频道: back to the channel watched before this one, at its place in its group. False when there is none. */
    public boolean previousChannel() {
        Channel target = state.getTrail().back(state.getChannel());
        if (target == null) return false;
        // Only the groups on the page: one behind a password is not, once the page has been made anew.
        List<Group> groups = new ArrayList<>();
        for (int i = 0; i < host.getGroupCount(); i++) groups.add(host.getGroup(i));
        int own = groups.indexOf(target.getGroup());
        if (own > 0) groups.add(0, groups.remove(own));
        Group group = null;
        int position = -1;
        // No longer in its group: taken out of the favourites meanwhile, it still has a place in another. Its name alone, which
        // another channel can have as well, counts only when nothing has its addresses.
        for (int i = 0; position < 0 && i < groups.size(); i++) position = (group = groups.get(i)).indexOfSame(target);
        for (int i = 0; position < 0 && i < groups.size(); i++) position = (group = groups.get(i)).getChannel().indexOf(target);
        if (position < 0) return false;
        group.setPosition(position);
        selectGroup(group);
        selectChannel(group.current());
        return true;
    }

    public void prevLine() {
        failedLines = 0;
        switchLine(false, true);
    }

    public void nextLine(boolean show) {
        failedLines = 0;
        switchLine(true, show);
    }

    private void switchLine(boolean next, boolean show) {
        Channel channel = state.getChannel();
        if (channel == null || channel.isOnly()) return;
        channel.switchLine(next);
        endBackoff.reset();
        host.renderLineSelection(channel, show);
        requestLive();
    }

    private void moveChannel(int delta) {
        Group group = state.getGroup();
        if (group == null || group.isEmpty()) return;
        int size = group.getChannel().size();
        int position = group.getPosition() + delta;
        boolean limit = position < 0 || position >= size;
        if (LiveSetting.isAcross() && limit) moveGroup(delta);
        else group.setPosition(limit ? wrap(position, size) : position);
        group = state.getGroup();
        if (group != null && !group.isEmpty()) selectChannel(group.current());
    }

    private void moveGroup(int delta) {
        int count = host.getGroupCount();
        if (count <= 1) return;
        Group current = state.getGroup();
        int position = host.getGroupPosition();
        for (int i = 0; i < count; i++) {
            position = wrap(position + delta, count);
            Group target = host.getGroup(position);
            if (target.equals(current)) return;
            if (target.skip() || target.isEmpty()) continue;
            state.setGroup(target);
            host.renderGroupSelection(target);
            host.renderGroupChannels(target);
            target.setPosition(delta > 0 ? 0 : target.getChannel().size() - 1);
            return;
        }
    }

    private int wrap(int position, int size) {
        return ((position % size) + size) % size;
    }

    // Walk every line once, wrapping past the last, so a channel left on a dead line can still recover line 1.
    private void fallbackAfterError() {
        Channel channel = state.getChannel();
        if (!LiveSetting.isChange() || channel == null || channel.isOnly() || channel.getUrls().isEmpty()) return;
        if (++failedLines >= channel.getUrls().size()) return;
        switchLine(true, true);
    }

    private void playNextProgram() {
        Channel channel = state.getChannel();
        if (channel == null) return;
        EpgData data = getNextEpgData(channel);
        if (data != null && selectEpg(data)) return;
        data = getCurrentEpgData(channel);
        if (data != null) host.renderEpgSelection(data);
        refresh();
    }

    private void requestLive() {
        Channel channel = state.getChannel();
        if (channel == null) return;
        LiveConfig.get().setKeep(channel);
        requestPlayback(LivePlayRequest.live(channel, C.TIME_UNSET), true);
    }

    private boolean requestCatchup(EpgData data, long startPositionMs) {
        Channel channel = state.getChannel();
        if (channel == null) return false;
        requestPlayback(LivePlayRequest.catchup(channel, data, startPositionMs), false);
        return true;
    }

    private void requestPlayback(LivePlayRequest request, boolean showProgress) {
        if (!host.isPlaybackServiceReady()) return;
        cancelReopen();
        state.setPendingRequest(request);
        host.stopPlaybackForRefresh();
        publishPlaybackMetadata(getEpgData(request));
        if (request.isCatchup()) host.onCatchupRequested();
        if (showProgress) host.showProgress();
        dataSource.getUrl(request);
    }

    private EpgData getEpgData(LivePlayRequest request) {
        return request.isCatchup() ? request.getCatchupData() : getCurrentEpgData(request.getChannel());
    }

    @Nullable
    private EpgData getNextEpgData(Channel channel) {
        if (channel == null) return null;
        Epg epg = channel.getData(host.getZoneId());
        int current = epg.getInRange();
        int position = epg.getSelected() + 1;
        return position <= current && position > 0 && position < epg.getList().size() ? epg.getList().get(position) : null;
    }

    @Nullable
    private EpgData getCurrentEpgData(Channel channel) {
        if (channel == null) return null;
        Epg epg = channel.getData(host.getZoneId()).selected();
        int position = epg.getSelected();
        return position >= 0 && position < epg.getList().size() ? epg.getList().get(position) : null;
    }

    private MediaMetadata publishPlaybackMetadata(@Nullable EpgData liveData) {
        LivePlayRequest request = state.getActiveRequest();
        Channel channel = request == null ? state.getChannel() : request.getChannel();
        EpgData data = request != null && request.isCatchup() ? request.getCatchupData() : liveData;
        MediaMetadata metadata = buildPlaybackMetadata(channel, data);
        state.setPlaybackMetadata(metadata);
        host.renderPlaybackMetadata(metadata);
        return metadata;
    }

    private MediaMetadata buildPlaybackMetadata(Channel channel, EpgData data) {
        String title = channel == null ? "" : channel.getShow();
        String logo = channel == null ? "" : channel.getLogo();
        String artist = data == null ? "" : data.format();
        String name = data == null ? "" : data.getTitle();
        return MediaItemFactory.buildMetadata(title, artist, logo, name);
    }

    private boolean cannotApply(PlaybackResult<LivePlayRequest> playback) {
        LivePlayRequest pending = state.getPendingRequest();
        LivePlayRequest request = playback.request();
        return pending == null || !pending.matches(request) || !request.matches(state.getChannel());
    }
}
