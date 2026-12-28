package com.fongmi.android.tv.playback.vod;

import androidx.media3.common.MediaMetadata;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.search.SeasonTitles;

import java.util.List;

public interface VodPlaybackHost {

    String getVodKey();

    String getVodId();

    void setVodId(String id);

    String getVodName();

    String getVodPic();

    String getVodMark();

    String getHistoryKey();

    boolean isSiteChangeable();

    boolean isFromCollect();

    boolean isHostFinishing();

    boolean isPlayerEmpty();

    boolean hasPlaybackSession();

    boolean isFullscreenForPlayback();

    boolean isLivePlayback();

    boolean canTrackPlaybackProgress();

    boolean canPreloadNext();

    /** The current line failed and is being tried again before falling back. */
    default void onPlaybackRetry() {
    }

    /**
     * quiet: the episode had not started yet (its first address failed at once), so nothing was
     * interrupted. Only the log tells it apart: no retry has a notice, the spinner stays (user 2026-12-23).
     */
    default void onPlaybackRetry(boolean quiet) {
        onPlaybackRetry();
    }

    default int preferredQualityPosition(Result result, int previousPosition) {
        return previousPosition;
    }

    long getPlayerPosition();

    long getPlayerDuration();

    void usePushId(String id);

    void onPlaybackRequested();

    void prepareSource(Vod item);

    void stopPlaybackForRefresh();

    void resetPlaybackForError(String msg);

    /** Lines refused for want of a drive login; a screen that lays the parts out overrides this. */
    default void resetPlaybackForLogin(com.fongmi.android.tv.cloudlogin.DriveLogins.Notice notice) {
        resetPlaybackForError(notice.text());
    }

    /**
     * The title, new here, was left at this place under another configuration: the user is asked whether to go on there, and
     * the answer given to answerElsewhere. number: of the episode, 0 when it is only known by its name; a film has no name either.
     */
    default void askElsewhere(int number, String episode, long position) {
    }

    /** Whether this page can put that question. */
    default boolean asksElsewhere() {
        return false;
    }

    /** That question no longer stands. */
    default void withdrawElsewhere() {
    }

    /** 播完本集停 is off again: another episode was picked. */
    default void renderStopAfter() {
    }

    /** The episode is over and nothing follows, as was wanted (setStopAfter). */
    default void onEpisodeStop() {
    }

    /** MPV forgets a seek that comes before its film is loaded. */
    default boolean isPlayerReadyToSeek() {
        return true;
    }

    void replay(long position);

    void startPlayback(Result result, boolean useParse, long startPositionMs, MediaMetadata metadata);

    boolean preloadPlayback(Result result, long startPositionMs, MediaMetadata metadata);

    void clearPreload();

    /** This episode's address is asked for; loadDanmaku follows when it plays. */
    default void awaitDanmaku(History history, Episode episode) {
    }

    void loadDanmaku(Result result, History history, Episode episode);

    void renderDetail(Vod item, History history);

    void renderVodUpdate(Vod item);

    void renderEmptyDetail();

    /**
     * The source in hand has nothing to play: what the page has of the title is shown, also on one made anew that is still
     * covered by the wait for its detail. history: of the source before, or null when none has opened.
     */
    void renderUnopened(History history);

    void renderFallbackName(String name);

    void renderFlags(List<Flag> items);

    void renderEpisodes(List<Episode> items);

    void renderFlagSelection(Flag item);

    void renderEpisodeSelection(Episode item);

    void renderReverseEpisodes(List<Episode> items, boolean scroll);

    void renderQuality(Result result, boolean visible);

    void renderQualityVisible(boolean visible);

    void renderSources(List<Vod> items);

    void renderHistory(History history);

    void renderUseParse(boolean useParse);

    void renderArtwork(String url);

    void renderDescription(String desc);

    void renderPlaybackMetadata(MediaMetadata metadata);

    void onDetailFallbackScheduled();

    void onDetailFallbackCancelled();

    void onSearchStarted(String keyword);

    void onSearchResult();

    void showDetailMessage(String msg);

    /** reason: why the one before is left; empty when it only failed. */
    void showSwitchLine(Flag flag, String reason);

    void showSwitchSource(Vod item, String reason);

    static String withReason(String reason, String text) {
        return reason.isEmpty() ? text : reason + "\n" + text;
    }

    void showNoNext(boolean reversed);

    void showNoPrev(boolean reversed);

    /** The page closes, with nothing to show. reason: to be said on the page behind it. */
    void finishVod(String reason);

    default void schedule(Runnable action, long ms) {
        com.fongmi.android.tv.App.post(action, ms);
    }

    default void unschedule(Runnable action) {
        com.fongmi.android.tv.App.removeCallbacks(action);
    }

    /** Whether the source of this title lists every season as a title of its own, and the page links them (短剧漫剧 on the TV). */
    default boolean linksSeasons() {
        return false;
    }

    /** Whether the source has films as well, so that a number behind a name is no season by itself. */
    default boolean listsFilms() {
        return false;
    }

    /** The source has answered with the title that is open: its seasons, or null when there is no other. */
    default void seasonsListed(SeasonTitles.Group group) {
    }

    /** The numbers of the title's seasons and the place of the open one; empty when there is no other. */
    default void renderSeasons(List<Integer> numbers, int open) {
    }

    /** Opens another season in place of this one, as a title of its own; in full screen it goes on there. */
    default void openSeason(String id, String name, String pic) {
    }

    /** The next season follows. */
    default void showNextSeason(int from, int to) {
    }

    /** The season is over or 下集 was pressed on its last episode, and the source is asked for the next one. */
    default void awaitSeason(boolean waiting) {
    }
}
