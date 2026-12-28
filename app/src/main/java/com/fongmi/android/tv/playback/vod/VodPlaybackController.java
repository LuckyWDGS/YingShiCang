package com.fongmi.android.tv.playback.vod;

import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Parse;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.SameName;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.cloudlogin.DriveLogins;
import com.fongmi.android.tv.cloudlogin.LoginWay;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.playback.PlaybackResult;
import com.fongmi.android.tv.playback.vod.VodPlaybackState.Carry;
import com.fongmi.android.tv.resource.ResourceHealth;
import com.fongmi.android.tv.utils.Util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;

public class VodPlaybackController {

    private static final String PUSH_PREFIX = "push://";
    private static final String SEARCH_PREFIX = "msearch:";

    private final VodPlaybackHost host;
    private final VodDataSource dataSource;
    private final VodPlaybackState state;
    private final VodHistoryPolicy historyPolicy;
    private final VodFallbackPolicy fallbackPolicy;
    private final VodPreloader preloader;
    private final VodSeasons seasons;
    // The lines on which the source's own detail, come after the question, has its episode; null: no such detail yet. The line that
    // plays is kept on the page with its episode, listed or not.
    private List<String> listed;
    private static final long BEGUN_MS = 3_000;
    private History lastHistory;
    // The request whose failure the screen shows, on whichever line: picking that line again, or pressing the
    // episode (retryShownFailure), asks it again. Forgotten once anything else is asked or something plays.
    private VodPlayRequest shownFailure;
    static final String PICKED_LINE_HINT = "\n已停在你选的线路，可重试或改选其他线路";
    // A title with one line, picked or not: there is no other to pick, and the TV has no row to press (user 2026-12-23).
    static final String ONLY_LINE_HINT = "\n可在选集里再点这一集重试";
    static final String CONFIG_REPLACED = "配置已更换，请重新查找这部影片";
    // When the source last answered this title's detail, on the controller's clock; -1 while only the kept copy is known.
    private long detailAt = -1;
    // The source's detail was asked again for the failure in hand: not twice until something plays.
    private boolean staleAsked;
    /**
     * A drive line's addresses stop working some hours after the detail they came from (a Xiaomi TV,
     * 2026-11-21 and 11-28: after 6-7 hours on standby the next episode answered 404 on every 夸克 line
     * and playback went over to another drive). Before such a failure counts against the line, the source
     * is asked for the detail again and the episode once more with its fresh address.
     */
    static final long STALE_DETAIL_MS = 60 * 60_000L;

    /**
     * An address call that failed within this long is a hiccup of the source's own service, not a line that
     * is down. A Xiaomi TV (2026-11-23) played two episodes of a line at 15 MB/s; the call for the third came
     * back without an address after 0.2s, the app went straight to the next line, at 1.3 MB/s with 44s of
     * buffering an episode, and stayed on it for the episodes after and in the history (user 2026-11-29:
     * fast one time, very slow from the history the next). Such a failure is now asked once more in place;
     * if the line is left all the same it is only for that episode. A failure that took longer (a
     * timeout) is not asked again: it would cost as long once more.
     */
    static final long QUICK_FAILURE_MS = 3_000;
    // After this many episodes in a row left that way, the line moved to is where playback stays.
    static final int HOME_RETURNS = 2;
    // When the address of the episode in hand was asked, on the controller's clock.
    private long addressAskedAt;
    // The request whose quick address failure has been asked again.
    private VodPlayRequest addressRetried;
    // The failure being handed over was a quick address failure.
    private boolean quickHandOver;
    // The line left after a quick address failure: the next episode is asked on it again, and it stays
    // the saved line meanwhile. Null when playback is where it is meant to be.
    private String homeLine;
    // The line last left that way and the episodes in a row it was left on.
    private String leftLine;
    private int leftTimes;

    // The first source of this chain with no line holding the episode wanted. When no other source has
    // it either, playback comes back here on the closest episode instead of stopping with every line
    // left to pick by hand (user 2026-11-15).
    private Origin origin;
    // The episode that was wanted, while that return is under way.
    private String settling;

    private record Origin(String key, String id, String name, String pic, Carry carry, String config) {
    }
    private final LongSupplier clock;

    public VodPlaybackController(VodPlaybackHost host, VodDataSource dataSource, VodPlaybackState state) {
        this(host, dataSource, state, new VodHistoryPolicy(), android.os.SystemClock::elapsedRealtime);
    }

    VodPlaybackController(VodPlaybackHost host, VodDataSource dataSource, VodPlaybackState state, VodHistoryPolicy historyPolicy, LongSupplier clock) {
        this.host = host;
        this.dataSource = dataSource;
        this.state = state;
        this.clock = clock;
        this.historyPolicy = historyPolicy;
        this.fallbackPolicy = new VodFallbackPolicy(this, state, host, dataSource);
        this.preloader = new VodPreloader(host, dataSource, state);
        this.seasons = new VodSeasons(this, host, dataSource, state, clock);
    }

    public void reset() {
        preloader.clear();
        cancelRetry();
        cachedDetail = false;
        deferredFailure = null;
        deferredError = null;
        origin = null;
        settling = null;
        carried = false;
        drawn = false;
        shownFailure = null;
        detailAt = -1;
        staleAsked = false;
        addressRetried = null;
        quickHandOver = false;
        leftLine = null;
        leftTimes = 0;
        setHomeLine(null);
        // Saved by the page before. With another title it is not what is watched: a source tried for that one opened on
        // the episode of this one (carry).
        lastHistory = null;
        // Opened a second time, a season leads on at its credits as it did the first time.
        endingAdvanced = null;
        startedRequest = null;
        listed = null;
        // The panel may be open over the season that follows.
        dropStopAfter();
        withdrawElsewhere();
        seasons.reset();
        state.reset();
        state.clearDetailConfigId();
    }

    private void setHomeLine(String line) {
        homeLine = line;
        historyPolicy.setSavedLine(line);
    }

    public void checkId() {
        String id = resolveVodId();
        if (isNoTitle(id)) detailEmpty("", false);
        else if (!state.isDetailRequested(host.getVodKey(), id)) requestDetail();
    }

    private String resolveVodId() {
        String id = host.getVodId();
        if (!id.startsWith(PUSH_PREFIX)) return id;
        host.usePushId(id.substring(PUSH_PREFIX.length()));
        return host.getVodId();
    }

    public void requestDetail() {
        // Another title or source: whatever the last one was waiting for no longer applies.
        cachedDetail = false;
        copyAside = null;
        deferredFailure = null;
        deferredError = null;
        seasons.interrupted();
        // After the wait: a result is checked against the revision of the configuration it was asked under.
        dataSource.awaitConfig(() -> {
            String key = host.getVodKey();
            String id = host.getVodId();
            state.setDetailRequest(key, id, dataSource.configUrl(), dataSource.configId());
            dataSource.detailContent(key, id);
        });
    }

    /**
     * The detail of the title on screen is wanted anew, by a plugin or a phone (RefreshEvent.DETAIL). Asked from the start
     * it calls off the address under way, and nobody asked for that again when the new detail had the same episode: the
     * spinner stayed for good (2026-12-23, found in review). While an address is awaited the detail comes as the source's
     * own does after the kept copy: the address goes on, and one that fails is asked again with the new detail.
     * Another configuration's sources are not asked: the lines on screen and the film are not of theirs.
     */
    public void refreshDetail() {
        if ((state.hasFlags() || state.isInPlace()) && isConfigReplaced()) return;
        if (!isAddressAwaited()) {
            requestDetail();
            return;
        }
        cachedDetail = true;
        dataSource.freshDetail(host.getVodKey(), host.getVodId());
    }

    // The lines on screen came from the copy kept the last time the title was opened; the source's own
    // answer has not come yet. A play address that fails meanwhile waits for it (deferredFailure) rather
    // than counting against the line: the source may need its detail asked first.
    private boolean cachedDetail;
    // The kept copy while the source itself is asked first (isShort): what there is when that has nothing usable to say.
    private Vod copyAside;
    private PlaybackResult<VodPlayRequest> deferredFailure;
    private String deferredError;
    private boolean deferredRefused;

    /**
     * Something is asked or plays: a failure from before has nothing left to say. One still waiting for the source's
     * detail stopped the episode picked meanwhile and asked it a second time (2026-12-23, found in review; 3.7.8 did
     * so too).
     */
    private void forgetFailure() {
        cancelRetry();
        shownFailure = null;
        deferredFailure = null;
        deferredError = null;
        deferredRefused = false;
    }

    public void onDetailResult(VodDetailResult detail) {
        if (detail == null || !detail.matches(host.getVodKey(), host.getVodId())) return;
        if (isConfigChanged()) {
            detailOutdated();
            return;
        }
        Result result = detail.result();
        if (detail.cached() && (isShort(result.getVod()) || isWatchedSeason(result.getVod()))) {
            copyAside = result.getVod();
            dataSource.freshDetail(host.getVodKey(), host.getVodId());
            return;
        }
        if (detail.cached()) {
            cachedDetail = true;
            deferredFailure = null;
            detailLoaded(result.getVod());
            return;
        }
        if (cachedDetail) {
            freshAfterCached(result);
            return;
        }
        boolean usable = !result.getList().isEmpty() && ResourceHealth.hasPlayableEntry(result.getVod());
        Vod copy = copyAside;
        copyAside = null;
        if (copy != null) DiagnosticLog.write(App.get(), "vod_detail_fresh", "usable=" + usable + " retry=false");
        if (copy != null && !usable) {
            detailLoaded(copy);
            return;
        }
        if (!usable && seasons.isLinked()) seasonUnopened();
        else if (!usable) {
            if (detailEmpty(result.getMsg(), false)) return;
        } else {
            detailAt = clock.getAsLong();
            detailLoaded(result.getVod());
        }
        host.showDetailMessage(result.getMsg());
    }

    /**
     * The kept copy lacks the episode the title is opened for. It is up to three days old, and a series still running has
     * grown since: taken for the source's word it had this source passed over, or played the closest episode, or the first
     * one when the title had been watched further on another source (2026-12-24, found in review). The source is asked
     * instead, as if nothing had been kept. Not on the way back to the first source (settling): that one has just said
     * itself that it has no such episode, and its closest is what is wanted.
     */
    private boolean isShort(Vod copy) {
        if (settling != null) return false;
        copy.checkName(host.getVodName());
        Carry value = carryHere();
        String wanted = value != null ? value.remarks() : historyPolicy.wanted(host.getHistoryKey(), getConfigId(), host.getVodMark(), copy.getName());
        for (Flag flag : copy.getFlags()) if (!flag.lacks(wanted)) return false;
        DiagnosticLog.write(App.get(), "vod_detail_short", "number=" + Util.getNumber(wanted) + " lines=" + copy.getFlags().size());
        return true;
    }

    /** A season opened from another one that was watched to its end starts again (applyDetail), if that is still its end. */
    private boolean isWatchedSeason(Vod copy) {
        return seasons.isLinked() && historyPolicy.isWatched(host.getHistoryKey(), getConfigId(), copy);
    }

    /**
     * The next season, or the one picked, does not open. A title just pressed closes its page then, back to where it was
     * pressed; here that is another season's page, and after the last episode in full screen it looked as if the app had
     * given up. The page stays and says so, with the row to try it again or to go back to the season before.
     */
    private void seasonUnopened() {
        String said = seasons.unopened();
        host.renderFlags(Collections.emptyList());
        host.renderEpisodes(Collections.emptyList());
        host.resetPlaybackForError(said);
    }

    /**
     * The configuration was loaded anew, or another put in its place, since anything was last asked for. An answer from
     * before is not used. It was dropped without a word, and so was every one after it: the spinner stayed for good
     * (2026-12-23, found in review).
     */
    private boolean isConfigChanged() {
        return state.getResourceRevision() != VodConfig.getDiscoveryRevision();
    }

    /**
     * Another one is in its place, whose sources do not know this title. Loaded anew it has the same ones; a pushed
     * address or a file of the device is of none, and plays under any.
     */
    boolean isConfigReplaced() {
        return isConfigChanged() && !SiteApi.PUSH.equals(host.getVodKey()) && !Objects.equals(state.getDetailConfig(), dataSource.configUrl());
    }

    /**
     * The number of the configuration this title is of, the last part of its key (its history, its favourite, the player's
     * film): of the one its detail was asked for under. With the number of the one in use, the film was no page's as soon
     * as a phone had put another configuration in place: it went on, but its end, its failures and its time no longer got
     * here, and no next episode followed (2026-12-23, found in review).
     */
    public int getConfigId() {
        Integer id = state.getDetailConfigId();
        return id == null ? dataSource.configId() : id;
    }

    private void detailOutdated() {
        boolean replaced = isConfigReplaced();
        DiagnosticLog.write(App.get(), "vod_config_changed", "for=detail replaced=" + replaced);
        if (!replaced) {
            // As in refreshDetail: asked from the start it would call off the address awaited.
            if (isAddressAwaited()) cachedDetail = true;
            if (cachedDetail) askAgain();
            else requestDetail();
            return;
        }
        cachedDetail = false;
        drawKept();
        // With its lines on screen the page waits for this detail only if an address does. What plays goes on.
        if (isAddressAwaited()) sayConfigReplaced();
        else if (!state.hasFlags()) {
            if (!detailEmpty(CONFIG_REPLACED, true)) host.showDetailMessage(CONFIG_REPLACED);
        }
    }

    private void addressOutdated() {
        boolean replaced = isConfigReplaced();
        DiagnosticLog.write(App.get(), "vod_config_changed", "for=address replaced=" + replaced);
        if (replaced) sayConfigReplaced();
        else askAgain();
    }

    /**
     * What is awaited is asked for again as soon as the configuration loaded anew is there. All of it at once: there is one
     * wait, and a later one takes its place (SiteViewModel.awaitConfig).
     */
    private void askAgain() {
        dataSource.awaitConfig(() -> {
            // Replaced after all meanwhile: the answer then finds it so and ends in words.
            if (!isConfigReplaced()) state.useCurrentRevision();
            if (state.getPendingRequest() != null && state.getPendingRequest() != shownFailure) askAddress();
            if (cachedDetail) dataSource.freshDetail(host.getVodKey(), host.getVodId());
        });
    }

    /** Final: no other line or source is tried. The episode pressed looks again: a switch that failed brings the old one back. */
    private void sayConfigReplaced() {
        forgetFailure();
        shownFailure = state.getActiveRequest();
        preloader.clear();
        host.resetPlaybackForError(CONFIG_REPLACED);
    }

    private void freshAfterCached(Result result) {
        cachedDetail = false;
        drawKept();
        PlaybackResult<VodPlayRequest> failed = deferredFailure;
        String error = deferredError;
        boolean refused = deferredRefused;
        deferredFailure = null;
        deferredError = null;
        deferredRefused = false;
        boolean usable = !result.getList().isEmpty() && ResourceHealth.hasPlayableEntry(result.getVod());
        if (usable) {
            Vod item = result.getVod();
            seasons.nameOf(item);
            History history = state.getHistory();
            if (history != null) {
                replaceVodId(history, item.getId());
                updateHistory(history, item);
            }
            detailAt = clock.getAsLong();
            state.setDetail(item);
            List<String> lines = state.elsewhere == null ? List.of() : item.getFlags().stream().filter(line -> Elsewhere.episode(state.elsewhere.episode().getName(), line.getEpisodes()) != null).map(Flag::getFlag).toList();
            refreshFlags(item.getFlags());
            // Or no longer has it at all.
            if (state.elsewhere != null) listed = lines;
            if (state.elsewhere != null && lines.isEmpty()) withdrawElsewhere();
            host.renderVodUpdate(item);
        }
        DiagnosticLog.write(App.get(), "vod_detail_fresh", "usable=" + usable + " retry=" + (failed != null || error != null));
        if (failed == null && error == null) return;
        // The address from the kept copy failed: ask it again now that the source has answered its detail,
        // or, when the source gave nothing usable, let that failure count as it would have.
        if (usable) refresh();
        else if (failed != null) onPlaybackResult(failed);
        else playbackError(error, refused);
    }

    public void updateVod(Vod item) {
        History history = state.getHistory();
        // Without one the next title's detail is awaited: this is of the one before. Without lines the next source's is, or it
        // did not open: the history is still the one of the source before, and its row went over to this one's id.
        if (history == null || !state.hasFlags() || preloader.isRequestPending()) return;
        String id = host.getVodId();
        replaceVodId(history, item.getId());
        // The detail awaited was asked for under the old id, and its answer is no longer taken for this title's.
        if (cachedDetail && !id.equals(host.getVodId())) dataSource.freshDetail(host.getVodKey(), host.getVodId());
        mergeFlags(item.getFlags());
        updateHistory(history, item);
        host.renderVodUpdate(item);
        publishActivePlaybackMetadata();
    }

    private void updateHistory(History history, Vod item) {
        String pic = item.getPic();
        String name = item.getName();
        boolean hasPic = !pic.isEmpty();
        boolean hasName = !name.isEmpty();
        if (hasPic) history.setVodPic(pic);
        if (hasName) history.setVodName(name);
        if (hasName || hasPic) historyPolicy.saveCurrent(history);
    }

    private void publishActivePlaybackMetadata() {
        Episode episode = findEpisode(state.getActiveRequest());
        if (episode != null) publishPlaybackMetadata(episode);
    }

    private void replaceVodId(History history, String id) {
        if (id.isEmpty() || id.equals(host.getVodId())) return;
        String oldKey = host.getHistoryKey();
        host.setVodId(id);
        String newKey = host.getHistoryKey();
        historyPolicy.replaceKey(history, newKey);
        Keep.replace(getConfigId(), oldKey, newKey);
    }

    public void onPlaybackResult(PlaybackResult<VodPlayRequest> playback) {
        if (playback == null || cannotApply(playback)) return;
        if (isConfigChanged()) {
            addressOutdated();
            return;
        }
        ResourceHealth.Status health = ResourceHealth.playbackStatus(playback.result(), playback.error());
        if (health != ResourceHealth.Status.AVAILABLE) {
            if (cachedDetail) {
                deferredFailure = playback;
                return;
            }
            // A drive that wants a login says so whatever the age of the detail.
            if (DriveLogins.loginNeeded(playback.request().getFlag(), playback.error()) == null && askStaleDetail()) {
                deferredFailure = playback;
                return;
            }
            boolean quick = quickFailure(playback, health);
            if (quick && !playback.request().matches(addressRetried)) {
                addressRetried = playback.request();
                DiagnosticLog.write(App.get(), "vod_address_retry", "ms=" + (clock.getAsLong() - addressAskedAt));
                requestSelectedEpisode();
                return;
            }
            seasons.addressAnswered();
            // A call the source speaks of as cancelled has failed too: dropped, it left the spinner for good. It says nothing of the line.
            if (!ResourceHealth.isCancellation(playback.error())) recordPlaybackHealth(playback.request(), health);
            preloader.clear();
            shownFailure = playback.request();
            DriveLogins.LoginNeeded login = loginNeeded(playback);
            // No room left on the user's drive: said, and otherwise as any failure (its other lines may do with less).
            String full = login != null ? null : DriveLogins.full(playback.request().getFlag(), playback.error());
            boolean kept = keepPickedLine("address");
            // A login refused says itself where to scan; asking again before that would only be refused again.
            if (login != null) host.resetPlaybackForLogin(DriveLogins.loginNotice(state.getLoginNeeded(), state.getLoginWay(), kept && !onlyLine() ? PICKED_LINE_HINT.trim() : ""));
            else host.resetPlaybackForError(withLoginHint(full != null ? full + "，请清理空间或扩容后再试" : health == ResourceHealth.Status.INVALID ? "此线路暂时没有可播放内容" : "此线路暂时无法连接") + retryHint(kept));
            if (kept) return;
            quickHandOver = quick;
            state.setSwitchReason(login != null ? login.reason() : full != null ? full : "");
            fallbackPolicy.playbackError();
            // Another source may first have to be looked for: the reason is said once one is taken.
            if (!state.isSelectFirstSource()) state.setSwitchReason("");
            quickHandOver = false;
            return;
        }
        // The drive answered with an address: the user has logged in since it was refused. (The TV's line row
        // reports every change of line as a pick, the app's own too, so a pick alone cannot clear this.)
        state.loggedIn(playback.request().getFlag());
        seasons.addressAnswered();
        applyPlaybackResult(playback.result(), playback.request());
    }

    /**
     * The address call failed fast and without the source saying why: a hiccup, where a refusal in the
     * source's own words (a login wanted, a file gone) or a line with nothing to play would only repeat itself.
     */
    private boolean quickFailure(PlaybackResult<VodPlayRequest> playback, ResourceHealth.Status health) {
        if (health != ResourceHealth.Status.TRANSIENT || clock.getAsLong() - addressAskedAt > QUICK_FAILURE_MS) return false;
        Throwable error = playback.error();
        if (error == null) return playback.result() == null;
        return error.getCause() == null && DriveLogins.loginNeeded(playback.request().getFlag(), error) == null;
    }

    /**
     * The source refused the line for want of a drive login (TCL log 2026-11-10: three sources and
     * thirteen lines were asked in turn, each answering 还没有配置夸克 Cookie, and the screen only said
     * it was changing lines). The screen now says so in the source's words, and the other lines of that
     * drive are passed over, in this source and in the ones tried after it.
     */
    private DriveLogins.LoginNeeded loginNeeded(PlaybackResult<VodPlayRequest> playback) {
        DriveLogins.LoginNeeded login = DriveLogins.loginNeeded(playback.request().getFlag(), playback.error());
        if (login == null) return null;
        LoginWay way = LoginWay.of(login, VodConfig.get().getSite(host.getVodKey()), VodConfig.get().getSites());
        if (state.addLoginNeeded(login, way)) DiagnosticLog.write(App.get(), "drive_login_needed", "family=" + login.family() + " kind=" + (login.missing() ? "missing" : "expired") + " lines=" + DriveLogins.describe(state.getFlags()) + " center=" + hasLoginCenter() + " entry=" + com.fongmi.android.tv.cloudlogin.DriveLoginEntry.available() + " way=" + way.label());
        return login;
    }

    /**
     * Why the line in hand is left, while the next one is chosen for it; empty when there is nothing to tell but that it
     * failed. Said on its own it was on the screen for a moment only: the next line's spinner took its place.
     */
    String switchReason() {
        return state.getSwitchReason();
    }

    /** Whether the configuration has a source named 配置中心, where such plugins take their logins. */
    private static boolean hasLoginCenter() {
        try {
            for (com.fongmi.android.tv.bean.Site site : VodConfig.get().getSites()) if (site.getName().contains("配置中心")) return true;
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    /** A failure of another kind, with the drives still waiting for a login named below it. */
    private String withLoginHint(String msg) {
        // Of a single line there are no others: refused, scanned in and then failing otherwise it was named as one.
        if (onlyLine() || state.getLoginNeeded().isEmpty()) return msg;
        java.util.List<String> drives = new java.util.ArrayList<>();
        for (DriveLogins.LoginNeeded login : state.getLoginNeeded()) if (!drives.contains(login.drive())) drives.add(login.drive());
        return msg + "\n其余线路需要先登录" + String.join("、", drives);
    }

    /** How to try again, below a failure that is final. Only there: 本片源没有第N集 looks elsewhere by itself. */
    private String retryHint(boolean kept) {
        return onlyLine() ? ONLY_LINE_HINT : kept ? PICKED_LINE_HINT : "";
    }

    private boolean onlyLine() {
        return state.getFlags().size() == 1;
    }

    private void applyPlaybackResult(Result result, VodPlayRequest request) {
        Episode episode = findEpisode(request);
        if (episode == null) return;
        applyPlaybackState(result, request);
        renderPlaybackResult(result);
        updatePlaybackPosition(result);
        startPlayback(result, startPositionMs(), episode);
        host.loadDanmaku(result, state.getHistory(), episode);
        preloader.update(result);
    }

    private void applyPlaybackState(Result result, VodPlayRequest request) {
        state.setQuality(result);
        state.setPlayingRequest(request);
        state.setUseParse(result.isUseParse());
        result.getUrl().set(host.preferredQualityPosition(result, state.getQualityPosition()));
    }

    private void renderPlaybackResult(Result result) {
        host.renderUseParse(state.isUseParse());
        host.renderQuality(result, result.getUrl().isMulti());
        if (result.hasDesc()) host.renderDescription(result.getDesc());
        if (result.hasArtwork()) host.renderArtwork(result.getArtwork());
    }

    private void updatePlaybackPosition(Result result) {
        if (result.hasPosition() && state.goal == null) state.getHistory().setPosition(result.getPosition());
    }

    private void startPlayback(Result result, long startPositionMs, Episode episode) {
        forgetFailure();
        MediaMetadata metadata = publishPlaybackMetadata(episode);
        host.startPlayback(result, state.isUseParse(), startPositionMs, metadata);
    }

    public void onSearchResult(Result result) {
        fallbackPolicy.onSearchResult(result);
    }

    public void onSeasonResult(VodSeasonResult result) {
        seasons.listed(result);
    }

    /** OK on a season in the row: that title opens in place of this one. */
    public void pickSeason(int index) {
        seasons.pick(index);
    }

    /** Every source has answered the search for other sources. */
    public void onSearchFinished() {
        fallbackPolicy.searchFinished();
    }

    /** The search is over and no source is left to try. */
    void sourcesExhausted() {
        Origin back = origin;
        origin = null;
        settling = null;
        if (back == null) return;
        // The way back is closed with its configuration; its closest episode would only be announced, not played.
        if (!Objects.equals(back.config(), dataSource.configUrl())) {
            sayConfigReplaced();
            return;
        }
        boolean here = back.key().equals(host.getVodKey()) && back.id().equals(host.getVodId()) && state.hasFlags() && state.getHistory() != null;
        DiagnosticLog.write(App.get(), "vod_episode_fallback", "number=" + Util.getNumber(back.carry().remarks()) + " back=" + !here);
        if (here) {
            state.setCarry(null);
            state.setPickedSource(true);
            settling = back.carry().remarks();
            selectFlag(entryFlag(state.getHistory()), true);
            settled();
            return;
        }
        // Other sources were tried since: this one's detail is asked again and opens as a source picked by hand.
        Vod item = new Vod();
        item.setId(back.id());
        item.setName(back.name());
        item.setPic(back.pic());
        item.setSite(com.fongmi.android.tv.bean.Site.get(back.key(), ""));
        // Saving the other sources' histories merged this one's away (one row per title), so what was
        // wanted is put on it again; keyless, because a carry is not applied to the history it came from.
        state.setCarry(back.carry().forAny());
        switchSource(item, false);
        settling = back.carry().remarks();
    }

    private void settled() {
        String wanted = settling;
        settling = null;
        if (wanted == null || !state.hasEpisode()) return;
        String name = state.getEpisode().getName();
        if (name.length() > 24) name = name.substring(0, 24) + "…";
        host.showDetailMessage("其他片源也没有第" + Util.getNumber(wanted) + "集，改为播放" + name);
    }

    /**
     * The user picked this line: a click on it, or the remote moving along the TV's line row. The row's
     * other reports never reach here: it repeats the app's own changes of line a layout pass later, and
     * one of those, taken for a pick, cancelled the change of source under way (LDPlayer 2026-11-12).
     * The line is asked whatever was known against it, and it is the line that stays.
     */
    public void pickFlag(Flag item) {
        if (!state.hasFlags()) return;
        Flag picked = resolveFlag(item);
        state.setPickedLine(picked.getFlag());
        // The user's own choice: nothing to go back to.
        leftLine = null;
        leftTimes = 0;
        setHomeLine(null);
        origin = null;
        // Nor is the episode this source lacks looked for any more: another source picked later opened on it.
        state.setCarry(null);
        state.setSelectFirstSource(false);
        if (picked.isSelected()) {
            // None of its episodes is in hand while 第20集 is looked for in other sources (episodeMissing): as on any other
            // line picked, the closest one plays. The press played nothing, and 正在查找其他片源 stayed for good, what was
            // found being only listed from then on (2026-12-24, found in review).
            if (picked.getEpisodes().stream().noneMatch(Episode::isSelected)) {
                selectFlag(item, true);
                return;
            }
            // Picked again after its failure was shown: asked once more.
            boolean again = isFailureInHand();
            shownFailure = null;
            if (again) refresh();
            return;
        }
        selectFlag(item, false);
    }

    /**
     * The episode in hand pressed again, on its card or on the preview, while its failure is what shows: its line
     * counts as picked by hand and is asked once more, with one line or several (user 2026-12-23: with one there
     * is no line to press). Judged before anything is picked: during a retry of the app's own, or once another
     * source was taken, the request that failed is no longer the one in hand, and nothing happens. The search for
     * other sources goes on and only lists what it finds.
     */
    public boolean retryShownFailure() {
        if (seasons.retry()) return true;
        if (!state.hasFlags() || !isFailureInHand()) return false;
        pickFlag(state.getFlag());
        return true;
    }

    // The very request, not one like it: a retry of the same episode is another request.
    private boolean isFailureInHand() {
        return shownFailure != null && shownFailure == state.getActiveRequest();
    }

    /** The address in hand was asked for and has neither come nor been given up, or will be asked for again once the
     *  source's detail is there: the spinner belongs on screen. */
    public boolean isAddressAwaited() {
        return deferredError != null || state.getPausedRetry() != null || state.getPendingRequest() != null && state.getPendingRequest() != shownFailure;
    }

    private void selectFlag(Flag item, boolean force) {
        if (!state.hasFlags()) return;
        Flag selected = resolveFlag(item);
        if (!force && selected.isSelected()) return;
        shownFailure = null;
        preloader.clear();
        for (Flag flag : state.getFlags()) flag.setSelected(selected);
        host.renderFlagSelection(selected);
        host.renderEpisodes(selected.getEpisodes());
        host.renderQualityVisible(false);
        seamless(selected);
    }

    /** A failed line handing over: the other lines' failures still count. */
    void fallbackFlag(Flag item) {
        if (quickHandOver && state.hasFlags()) leaveForNow(state.getFlag().getFlag());
        selectFlag(item, false);
    }

    /** The line is left after a quick address failure: the next episode is asked on it again, twice in a row at most. */
    private void leaveForNow(String line) {
        if (homeLine != null) return;
        if (!line.equals(leftLine)) {
            leftLine = line;
            leftTimes = 0;
        }
        boolean again = ++leftTimes < HOME_RETURNS;
        DiagnosticLog.write(App.get(), "vod_line_home", "outcome=" + (again ? "left" : "given_up") + " times=" + leftTimes);
        if (again) setHomeLine(line);
    }

    public void selectEpisode(Episode item) {
        dropStopAfter();
        selectEpisode(item, true);
    }

    /** byHand: 下集, 上集 or a card pressed, where it is otherwise the next one after an episode that is over. */
    private void selectEpisode(Episode item, boolean byHand) {
        if (!state.hasFlags()) return;
        withdrawElsewhere();
        if (!byHand) state.places.forget(state.getHistory());
        origin = null;
        // Picked while another one is looked for in other sources (episodeMissing): this one is watched from here on, and
        // the next source opens on it. It still opened on the other one (2026-12-24, found in review).
        state.setCarry(null);
        state.clearFailedLines();
        if (returnHome(item, byHand)) return;
        playSelected(item, byHand);
    }

    /** Another episode, while playback is on a line it only passed to: the line that was left is asked for it. */
    private boolean returnHome(Episode item, boolean byHand) {
        String line = homeLine;
        if (line == null) return false;
        setHomeLine(null);
        if (!state.hasFlags() || item == null) return false;
        Flag home = null;
        for (Flag flag : state.getFlags()) if (flag.getFlag().equals(line)) home = flag;
        if (home == null || home == state.getFlag() || state.needsLogin(home)) return false;
        Episode same = home.same(item.getName());
        if (same == null) return false;
        DiagnosticLog.write(App.get(), "vod_line_home", "outcome=return");
        moveTo(home, same, byHand);
        return true;
    }

    private void moveTo(Flag line, Episode episode, boolean byHand) {
        preloader.clear();
        for (Flag flag : state.getFlags()) flag.setSelected(line);
        host.renderFlagSelection(line);
        host.renderEpisodes(line.getEpisodes());
        host.renderQualityVisible(false);
        playSelected(episode, byHand);
    }

    /** Asked once the title is on the page; what it opened on goes on loading behind the question. */
    private void askElsewhere(History history) {
        // Neither with a place of its own, or one of another source here, nor in the middle of a change of source.
        if (!host.asksElsewhere() || state.isInPlace() || carried || !state.hasFlags() || !host.getVodMark().isEmpty() || SiteApi.PUSH.equals(host.getVodKey())) return;
        if (history.getCreateTime() > 0 || history.getPosition() > 0) return;
        state.elsewhere = historyPolicy.elsewhere(host.getHistoryKey(), getConfigId(), history.getVodName(), state.getFlags(), state.getFlag());
        if (state.elsewhere == null) return;
        listed = null;
        DiagnosticLog.write(App.get(), "vod_elsewhere", "outcome=asked number=" + numberOf(state.elsewhere) + " by=" + (state.elsewhere.surely() ? "id" : "name"));
        showElsewhere();
    }

    private void showElsewhere() {
        Elsewhere.Place place = state.elsewhere;
        host.askElsewhere(numberOf(place), isFilm(place) ? "" : place.episode().getName(), place.row().getPosition());
    }

    /** The only one there is, a film, has no number, whatever its file is called. */
    private int numberOf(Elsewhere.Place place) {
        return isFilm(place) ? 0 : Math.max(0, Elsewhere.number(place.episode().getName()));
    }

    private boolean isFilm(Elsewhere.Place place) {
        Flag line = findFlag(Flag.create(place.line()));
        return line != null && line.getEpisodes().size() == 1;
    }

    private void withdrawElsewhere() {
        if (state.elsewhere == null) return;
        state.elsewhere = null;
        host.withdrawElsewhere();
    }

    /** Back: what began behind the question goes on. */
    public void leaveElsewhere() {
        if (state.elsewhere == null) return;
        state.elsewhere = null;
        DiagnosticLog.write(App.get(), "vod_elsewhere", "outcome=left");
    }

    /** goOn: from the place under the other configuration; otherwise from the beginning. */
    public void answerElsewhere(boolean goOn) {
        Elsewhere.Place place = state.elsewhere;
        state.elsewhere = null;
        if (place == null) return;
        DiagnosticLog.write(App.get(), "vod_elsewhere", "outcome=" + (goOn ? "taken" : "declined"));
        if (!state.hasFlags() || state.getHistory() == null) return;
        if (!goOn) {
            startOver();
            return;
        }
        Flag line = lineWith(place);
        if (line == null) return;
        Episode episode = Elsewhere.episode(place.episode().getName(), line.getEpisodes());
        long position = place.row().getPosition(), duration = place.row().getDuration();
        // Another source that is being looked for since a failure does not take this one's place when it is found.
        state.setSelectFirstSource(false);
        if (episode.isSelected()) {
            // The pause before a retry is over: what is asked for now is the retry.
            boolean retry = state.getPausedRetry() != null;
            cancelRetry();
            boolean awaited = isAddressAwaited(), asked = state.getPendingRequest() != null && state.getPendingRequest() != shownFailure;
            boolean seekable = !retry && shownFailure == null && !host.isPlayerEmpty() && host.isPlayerReadyToSeek();
            // The film in the player, failed or not loaded yet, is let go first: its own few seconds would be saved over the place.
            if (!asked && (awaited || !seekable)) {
                saveCurrentHistory();
                host.stopPlaybackForRefresh();
            }
            state.getHistory().setPosition(position);
            state.getHistory().setDuration(duration);
            state.goal = new VodPlaybackState.Goal(episode.getName(), position, duration);
            // An address still awaited starts there by itself.
            if (awaited) return;
            if (seekable) host.replay(startPositionMs());
            else requestSelectedEpisode();
            return;
        }
        origin = null;
        state.clearFailedLines();
        state.places.bring(episode, position, duration);
        if (line == state.getFlag()) playSelected(episode, true);
        else moveTo(line, episode, true);
    }

    /** 从头看: it went on behind the question, for as long as that took to read, or from a place the source knows. */
    private void startOver() {
        History history = state.getHistory();
        if (!state.hasEpisode()) return;
        boolean begun = startedRequest != null && startedRequest == state.getPlayingRequest() && shownFailure == null && !host.isPlayerEmpty();
        if (begun && host.isPlayerReadyToSeek()) {
            if (host.getPlayerPosition() < BEGUN_MS) return;
            history.setPosition(C.TIME_UNSET);
            host.replay(startPositionMs());
            return;
        }
        boolean placed = history.getPosition() > 0;
        history.setPosition(C.TIME_UNSET);
        state.goal = new VodPlaybackState.Goal(state.getEpisode().getName(), C.TIME_UNSET, C.TIME_UNSET);
        // Still awaited, or to be asked for again, it begins there by itself. One that is loading, or whose web page is
        // being searched, was given the source's place.
        if (!placed || isAddressAwaited() || state.getPlayingRequest() == null || shownFailure != null || state.getPausedRetry() != null) return;
        host.stopPlaybackForRefresh();
        requestSelectedEpisode();
    }

    /** The line in hand when it has the episode: the one the question was asked with may have failed since. The source's own detail may have other lines. */
    private Flag lineWith(Elsewhere.Place place) {
        String name = place.episode().getName();
        List<Flag> lines = new ArrayList<>(state.getFlags());
        lines.removeIf(line -> listed != null && !listed.contains(line.getFlag()) || Elsewhere.episode(name, line.getEpisodes()) == null);
        if (lines.contains(state.getFlag())) return state.getFlag();
        Flag first = findFlag(Flag.create(place.line()));
        if (first != null && lines.remove(first)) lines.add(0, first);
        for (Flag line : lines) if (!state.hasFailedLine(line) && !state.needsLogin(line)) return line;
        return lines.isEmpty() ? null : lines.get(0);
    }

    private void playSelected(Episode item, boolean byHand) {
        if (!state.hasFlags()) return;
        saveCurrentHistory();
        History history = state.getHistory();
        if (byHand) state.places.leave(history);
        select(item);
        boolean back = byHand && state.places.goBack(history, state.getFlag(), item);
        state.goal = back ? new VodPlaybackState.Goal(item.getName(), history.getPosition(), history.getDuration()) : null;
        host.renderEpisodeSelection(item);
        playEpisode(item);
    }

    private void select(Episode item) {
        // A fresh selection owns playback; late fallback search batches may only
        // update the candidate list until this selection itself fails.
        state.setSelectFirstSource(false);
        // Come back to, an episode leads on at its credits once more.
        endingAdvanced = null;
        Flag selected = state.getFlag();
        for (Flag flag : state.getFlags()) flag.toggle(flag == selected, item);
        historyPolicy.updateEpisode(state.getHistory(), state.getFlag(), item);
    }

    private void playEpisode(Episode item) {
        Result result = preloader.consume(item);
        host.stopPlaybackForRefresh();
        if (result == null) requestSelectedEpisode();
        else applyPlaybackResult(result, VodPlayRequest.create(host.getVodKey(), state.getFlag(), item));
    }

    public void selectQuality(Result result) {
        if (!state.hasEpisode()) return;
        state.setSelectFirstSource(false);
        state.setQuality(result);
        state.setQualityPosition(result.getUrl().getPosition());
        preloader.clear();
        startPlayback(result, host.getPlayerPosition(), state.getEpisode());
        // The new address knows nothing of the danmaku that was found or picked for this episode.
        host.loadDanmaku(result, state.getHistory(), state.getEpisode());
        preloader.preloadNext();
    }

    public void selectParse(Parse item) {
        VodConfig.get().setParse(item);
        refresh();
    }

    private void mergeFlags(List<Flag> items) {
        if (items.isEmpty()) return;
        if (state.hasFlags()) {
            Flag activated = state.getFlag();
            for (Flag item : items) mergeFlag(activated, item);
            host.renderFlags(state.getFlags());
        } else {
            state.setFlags(items);
            host.renderFlags(state.getFlags());
        }
    }

    /**
     * The source's own lines after a start on the kept copy: its order and its lines, each line of the
     * same name keeping its place in memory with fresh addresses (Flag.refreshEpisodes). A line the
     * source no longer lists goes, unless it is the one playing: left in, it was tried in turn with
     * addresses that could not work (a TV on 2026-11-28 went through six 夸克 lines, two of them left over).
     */
    private void refreshFlags(List<Flag> items) {
        if (items.isEmpty()) return;
        if (!state.hasFlags()) {
            DriveLogins.prefer(items);
            state.setFlags(items);
            host.renderFlags(state.getFlags());
            return;
        }
        boolean rev = state.getHistory() != null && state.getHistory().isRevSort();
        Flag activated = state.getFlag();
        List<Flag> fresh = new java.util.ArrayList<>(items);
        DriveLogins.prefer(fresh);
        List<Flag> merged = new java.util.ArrayList<>(fresh.size() + 1);
        boolean held = false;
        for (Flag item : fresh) {
            Flag target = findFlag(item);
            if (target == null) {
                if (rev) Collections.reverse(item.getEpisodes());
                merged.add(item);
                continue;
            }
            target.refreshEpisodes(item.getEpisodes(), rev);
            if (target == activated) held = true;
            merged.add(target);
        }
        if (!held) merged.add(Math.min(state.getFlagPosition(), merged.size()), activated);
        state.setFlags(merged);
        host.renderFlags(state.getFlags());
        host.renderFlagSelection(activated);
        host.renderEpisodes(activated.getEpisodes());
    }

    /** Whether the line in hand is the one the user picked: its failure is shown and nothing else is tried. */
    private boolean keepPickedLine(String kind) {
        String pickedLine = state.getPickedLine();
        if (pickedLine == null || !state.hasFlags() || !pickedLine.equals(state.getFlag().getFlag())) return false;
        DiagnosticLog.write(App.get(), "vod_line_kept", "kind=" + kind + " line=" + DriveLogins.family(pickedLine) + " lines=" + state.getFlags().size());
        return true;
    }

    /**
     * Asks the source for this title's detail again when the one in hand is old, once per failure. The
     * failure waits for the answer exactly as one after a start on the kept copy does (freshAfterCached).
     */
    private boolean askStaleDetail() {
        long now = clock.getAsLong();
        if (staleAsked || detailAt < 0 || now - detailAt < STALE_DETAIL_MS || !state.hasFlags() || isConfigReplaced()) return false;
        staleAsked = true;
        cachedDetail = true;
        deferredFailure = null;
        deferredError = null;
        DiagnosticLog.write(App.get(), "vod_detail_stale", "ageMin=" + (now - detailAt) / 60_000 + " line=" + DriveLogins.family(state.getFlag().getFlag()));
        host.showDetailMessage("线路地址可能已过期，正在重新获取");
        dataSource.freshDetail(host.getVodKey(), host.getVodId());
        return true;
    }

    public void selectSource(Vod item) {
        // Its key can stand for another source in the configuration in use now.
        if (fallbackPolicy.dropForeign()) {
            host.showDetailMessage("站源已变更，请重新选择");
            return;
        }
        origin = null;
        // The card can tell the year where the detail does not.
        if (!item.getYear().isEmpty()) state.setYear(item.getYear());
        switchSource(item, false);
    }

    void fallbackSource(Vod item) {
        switchSource(item, true);
    }

    private void switchSource(Vod item, boolean autoFallback) {
        // The way back to the first source ends here (sourcesExhausted sets it anew): another one, taken before the first had
        // answered, was said to lack the very episode it opened on (2026-12-24, found in review).
        settling = null;
        cancelRetry();
        // First of all: it is where the time reached comes from that the next source goes on at, and the way back here.
        saveCurrentHistory();
        state.setPickedLine(null);
        shownFailure = null;
        detailAt = -1;
        staleAsked = false;
        state.setCarry(carry());
        state.setDramas(dramas());
        if (state.getDramas().contains(host.getHistoryKey())) historyPolicy.mark(host.getHistoryKey(), getConfigId(), isOpened() ? state.getHistory().getVodName() : host.getVodName());
        if (!autoFallback) leaveSource();
        state.setInPlace(true);
        state.setUnopened(false);
        state.setPickedSource(!autoFallback);
        state.setSelectFirstSource(false);
        state.setAutoFallback(autoFallback);
        // Saved on its own line; the lines of the next source are other lines.
        addressRetried = null;
        leftLine = null;
        leftTimes = 0;
        setHomeLine(null);
        // Another source's files can be cut otherwise.
        state.places.clear();
        listed = null;
        withdrawElsewhere();
        preloader.clear();
        seasons.sourceSwitched();
        state.clearPlayRequest();
        // The key is the next source's from here on, its lines come with its detail. The old ones, still on screen,
        // were asked for under the new key when 下集, a card or a line was pressed in between (2026-12-23, found in
        // review): with none in hand such a press does nothing, and the carry opens the episode being watched.
        state.setFlags(Collections.emptyList());
        state.setDetail(null);
        state.clearDetailConfigId();
        host.prepareSource(item);
        // The failure of the source before stayed on the screen while the one picked after it was asked, which can take many
        // seconds. Only for a pick: that ends in the film or in words. Nor is the page emptied under it for a source tried
        // before: the words and the other sources were then behind the empty picture.
        if (!autoFallback) {
            host.onDetailFallbackCancelled();
            host.onPlaybackRequested();
        }
        requestDetail();
    }

    /** A pending carry survives a source whose detail failed; otherwise it is taken from what is watched now. */
    private Carry carry() {
        if (state.getCarry() != null) return state.getCarry();
        History history = state.getHistory() != null ? state.getHistory() : lastHistory;
        if (history == null) {
            // The title the page was opened for has nothing here. An episode it was opened for goes along by itself.
            history = !state.isInPlace() && host.getVodMark().isEmpty() ? historyPolicy.leftWith(host.getHistoryKey(), getConfigId(), host.getVodName()) : null;
            return history == null ? null : Carry.of(history);
        }
        return history.getVodRemarks().isEmpty() ? null : Carry.of(history);
    }

    /** The 短剧 watched here: the one in hand, and those another source goes on with. One picked that did not open is not it. */
    private List<String> dramas() {
        // Not in place yet, it is the title the page was opened for, which may have had nothing to open.
        if (state.getDramas() == null) state.setDramas(historyPolicy.dramasOf(host.getHistoryKey(), getConfigId(), host.getVodName()));
        boolean inHand = state.hasFlags() || !state.isInPlace();
        if (!inHand || !isDrama(host.getVodKey())) return state.getDramas();
        String key = host.getHistoryKey();
        // The other one of the name, picked by hand: another title from here on.
        return SameName.goesOn(state.getDramas(), key, this::isDrama) ? SameName.with(state.getDramas(), key) : historyPolicy.dramasOf(key, getConfigId(), host.getVodName());
    }

    private boolean isDrama(String site) {
        return historyPolicy.isDrama(getConfigId(), site);
    }

    /** The source of the 短剧 watched here has another one of its name: no other source for it. */
    boolean isOtherDrama(Vod item) {
        return !SameName.goesOn(dramas(), item.getSiteKey() + AppDatabase.SYMBOL + item.getId() + AppDatabase.SYMBOL + getConfigId(), this::isDrama);
    }

    // What goes along to the title in hand. To the other 短剧 of the name nothing does; kept until one opens, for the way back.
    private Carry carryHere() {
        return state.getDramas() == null || SameName.goesOn(state.getDramas(), host.getHistoryKey(), this::isDrama) ? state.getCarry() : null;
    }

    private boolean applyCarry(History history) {
        // The detail of a source that has not played is given again (asked anew, or for a page made anew): its place is in no row.
        History held = state.getHistory();
        if (state.getCarry() == null && held != null && held.isCarried() && held.equals(history)) state.setCarry(Carry.of(held));
        Carry value = carryHere();
        // Another title of its name: what was meant for the one left ends with it.
        if (state.getCarry() != null && value == null) {
            state.goal = null;
            dropStopAfter();
        }
        state.setCarry(null);
        if (value == null || value.key().equals(history.getKey())) return false;
        if (value.flag() != null && !value.flag().isEmpty()) history.setVodFlag(value.flag());
        history.setVodRemarks(value.remarks());
        // Another source's file: the time counts only while it is the same episode (seamless resets it otherwise).
        history.setPosition(value.duration() > 0 ? value.position() : C.TIME_UNSET);
        history.setDuration(value.duration() > 0 ? value.duration() : C.TIME_UNSET);
        history.carriedFrom(value.from());
        return true;
    }

    public void search(String keyword) {
        origin = null;
        fallbackPolicy.search(keyword, false);
    }

    public void manualSwitchSource() {
        origin = null;
        fallbackPolicy.manualSwitchSource();
    }

    public void playbackError(String msg) {
        playbackError(msg, false);
    }

    // The source's own local server answered the play address with an HTTP error: one retry, not two.
    static final int REFUSED_RETRIES = 1;

    /**
     * sourceRefused: the address was the source plugin's local server and it answered with an HTTP error
     * (phone 2026-11-16: 短剧漫剧's server answered 500 to every request because its own upstream call
     * came back empty; twelve requests and 27s passed before the screen said anything). The first retry
     * still asks the address again, which is what a server that was only restarting needs; a second
     * round of the same answer is not waited for. Nor is it of a web page that was searched for an address
     * the whole time it is given (user 2026-12-28: in the logs the second round never found one).
     */
    public void playbackError(String msg, boolean sourceRefused) {
        playbackError(msg, sourceRefused, false);
    }

    // Before the source is asked for another address the second time, when a server refused the one before at once.
    static final long REFUSED_PAUSE_MS = 1000;

    /**
     * addressRefused: a server elsewhere refused the address and was asked only once (RefusedAddressPolicy). The player used
     * to ask it four times over some seconds, in which some servers come round: a second is left for that.
     */
    public void playbackError(String msg, boolean sourceRefused, boolean addressRefused) {
        // The address refused was started once more by a press while a new one is waited for (a second): it is refused again,
        // and the new one is asked for all the same. It used to count as the last failure of the line.
        if (state.getPausedRetry() != null && state.getPausedRetry() == state.getPlayingRequest()) {
            host.onPlaybackRequested();
            return;
        }
        cancelRetry();
        // The same address started once more (OK in full screen) and failed again: nothing shown until it is dealt with.
        shownFailure = null;
        if (cachedDetail) {
            deferError(msg, sourceRefused);
            return;
        }
        VodPlayRequest playing = state.getPlayingRequest();
        // Never played and the detail is old: its addresses are the first suspect, before the same one is
        // asked twice more. A stall in something that was playing is retried in place first.
        if (playing != null && !playing.matches(startedRequest) && askStaleDetail()) {
            deferError(msg, sourceRefused);
            return;
        }
        if (state.getRetries().take(playing, clock.getAsLong(), sourceRefused ? REFUSED_RETRIES : VodRetryBudget.RETRIES)) {
            // Xiaomi TV 2026-11-14: at every episode change the plugin's first address answered 500 for
            // 3s (its local component was restarting) and the retry played. The log tells such a retry apart;
            // the screen shows the spinner for every one and says nothing (user 2026-12-23).
            host.onPlaybackRetry(state.getRetries().used() == 1 && !playing.matches(startedRequest));
            if (addressRefused && state.getRetries().used() > 1) {
                state.setPausedRetry(playing);
                host.onPlaybackRequested();
                host.schedule(retryDue, REFUSED_PAUSE_MS);
            } else refresh();
            return;
        }
        if (askStaleDetail()) {
            deferError(msg, sourceRefused);
            return;
        }
        preloader.clear();
        // Of the request that played, never of one asked since.
        shownFailure = playing;
        boolean kept = keepPickedLine("player");
        host.resetPlaybackForError(withLoginHint(msg) + retryHint(kept));
        if (kept) return;
        // Player/decoder events do not carry a resource request token. Never use
        // an old stream's error to blacklist a newly selected resource.
        fallbackPolicy.playbackError();
    }

    private final Runnable retryDue = this::retryAfterPause;

    /** The address to be asked for again after a moment. Whatever is asked, picked or opened meanwhile takes its place. */
    private void retryAfterPause() {
        VodPlayRequest due = state.getPausedRetry();
        state.setPausedRetry(null);
        if (due == null || due != state.getPlayingRequest() || !due.matches(state.getActiveRequest())) return;
        // The player may be another page's by now: a cast that began in that second was stopped by this. Seen again, the
        // page finds the player without its film and asks by itself (onReclaim).
        if (host.isHostFinishing() || !host.hasPlaybackSession()) return;
        // 换源 pressed meanwhile waits for the first source to be found.
        boolean waiting = state.isSelectFirstSource();
        refresh();
        if (waiting) state.setSelectFirstSource(true);
    }

    private void cancelRetry() {
        if (state.getPausedRetry() == null) return;
        state.setPausedRetry(null);
        host.unschedule(retryDue);
    }

    /** The page goes. One made in its place (another font size) asks again itself: onPlaybackServiceReady. */
    public void release() {
        host.unschedule(retryDue);
    }

    /** The player's failure waits for the source's detail, after which the film is asked for again: the spinner stands meanwhile. */
    private void deferError(String msg, boolean sourceRefused) {
        deferredError = msg;
        deferredRefused = sourceRefused;
        host.onPlaybackRequested();
    }

    private void recordPlaybackHealth(VodPlayRequest request, ResourceHealth.Status status) {
        if (isConfigChanged() || findEpisode(request) == null) return;
        ResourceHealth.recordPlayback(host.getVodKey(), host.getVodId(), request, state.getFlags(), status, state.getResourceRevision());
    }

    // The request that last reached READY: a failure of any other request happened before it played.
    private VodPlayRequest startedRequest;

    /** The episode now to be played has not played on this page, neither under this address nor under one it had before. */
    public boolean isUntried() {
        Episode episode = findEpisode(state.getPlayingRequest());
        return episode != null && episode != findEpisode(startedRequest);
    }

    public void playbackReady() {
        if (state.getPlayingRequest() == null) return;
        startedRequest = state.getPlayingRequest();
        state.goal = null;
        // Also one that waits: the same address was started once more (OK in full screen) and plays, and the source's
        // detail, when it comes, must not stop the film for it.
        forgetFailure();
        origin = null;
        staleAsked = false;
        addressRetried = null;
        // The line that had been left plays again: its failures are forgotten.
        if (state.hasFlags() && state.getFlag().getFlag().equals(leftLine)) {
            leftLine = null;
            leftTimes = 0;
        }
        state.getRetries().ready(clock.getAsLong());
        state.clearFailedLines();
        state.setSelectFirstSource(false);
    }

    /** Captured when the actual media starts, never inferred from a later UI selection. */
    public java.util.function.Consumer<Boolean> playbackObservation() {
        VodPlayRequest request = state.getPlayingRequest();
        long revision = state.getResourceRevision();
        String site = host.getVodKey(), id = host.getVodId();
        return ready -> {
            if (request == null || state.getPlayingRequest() != request || !request.matches(state.getActiveRequest())
                    || revision != state.getResourceRevision() || revision != VodConfig.getDiscoveryRevision()
                    || !site.equals(host.getVodKey()) || !id.equals(host.getVodId())) return;
            recordPlaybackHealth(request, ready ? ResourceHealth.Status.AVAILABLE : ResourceHealth.Status.TRANSIENT);
        };
    }

    public void playbackEnded() {
        if (state.stopAfter) {
            state.stopAfter = false;
            host.onEpisodeStop();
        } else nextEpisode(true, true);
    }

    /** Another episode was picked. */
    private void dropStopAfter() {
        if (!state.stopAfter) return;
        state.stopAfter = false;
        host.renderStopAfter();
    }

    public boolean isStopAfter() {
        return state.stopAfter;
    }

    /** For the episode in hand alone: over once it has stopped there, and when another one is picked. */
    public void setStopAfter(boolean stop) {
        state.stopAfter = stop;
        // Its credits may have been reached: the next season that is being looked up for them does not follow either.
        if (stop) seasons.stay();
    }

    public void replay() {
        seasons.stay();
        if (ownHistory() != null) ownHistory().setPosition(C.TIME_UNSET);
        if (host.isPlayerEmpty()) refresh();
        else host.replay(startPositionMs());
    }

    public void refresh() {
        if (seasons.retry()) return;
        state.setSelectFirstSource(false);
        saveCurrentHistory();
        preloader.clear();
        host.stopPlaybackForRefresh();
        restorePlaybackSelection(state.getPlayingRequest());
        requestSelectedEpisode();
    }

    public void onPlaybackServiceReady() {
        MediaMetadata metadata = state.getPlaybackMetadata();
        if (metadata != null) host.renderPlaybackMetadata(metadata);
        fallbackPolicy.showSources();
        VodPlayRequest request = state.getPlayingRequest();
        boolean due = request != null && request == state.getPausedRetry();
        state.setPausedRetry(null);
        if (due) {
            host.onPlaybackRequested();
            refresh();
            return;
        }
        if (request == null || host.hasPlaybackSession()) return;
        restorePlaybackSelection(request);
        requestSelectedEpisode();
    }

    private void requestSelectedEpisode() {
        if (state.hasEpisode()) requestPlayer(state.getFlag(), state.getEpisode());
    }

    public void nextEpisode(boolean notify) {
        nextEpisode(notify, false);
    }

    /** ended: the episode is over, where it is otherwise 下集 that was pressed. */
    private void nextEpisode(boolean notify, boolean ended) {
        if (!state.hasEpisode() || moveEpisode(isRevPlay() ? -1 : 1, !ended)) return;
        if (seasons.offered() && isTitleOver() && seasons.goOn(ended, notify)) return;
        if (notify) sayNoNext();
    }

    void sayNoNext() {
        sayNoEpisode(isRevPlay() ? -1 : 1);
    }

    public void prevEpisode(boolean notify) {
        int offset = isRevPlay() ? 1 : -1;
        if (state.hasEpisode() && !moveEpisode(offset, true) && notify) sayNoEpisode(offset);
    }

    private boolean isRevPlay() {
        return state.getHistory() != null && state.getHistory().isRevPlay();
    }

    private void sayNoEpisode(int offset) {
        if (offset > 0) host.showNoNext(isRevPlay());
        else host.showNoPrev(isRevPlay());
    }

    /** False at the end of the line. */
    private boolean moveEpisode(int offset, boolean byHand) {
        Episode item = state.getRelativeEpisode(offset);
        DiagnosticLog.write(App.get(), "vod_episode_move", "offset=" + offset + " from=" + state.getFlag().getPosition() + " to=" + state.getFlag().getEpisodes().indexOf(item) + " of=" + state.getFlag().getEpisodes().size());
        if (item.isSelected()) return false;
        if (byHand) dropStopAfter();
        selectEpisode(item, byHand);
        return true;
    }

    /** The end of the line is that of the title: under 倒序 it is the first episode, and another line can have more. */
    private boolean isTitleOver() {
        History history = state.getHistory();
        return history != null && history.isRevSort() == history.isRevPlay() && VodSeasons.isWhole(state.getFlag(), state.getFlags());
    }

    public void reverseEpisode(boolean scroll) {
        if (!state.hasFlags()) return;
        for (Flag flag : state.getFlags()) reverseEpisodes(flag);
        host.renderReverseEpisodes(state.getFlag().getEpisodes(), scroll);
    }

    private void reverseEpisodes(Flag flag) {
        List<Episode> episodes = flag.getEpisodes();
        int position = flag.getPosition();
        Collections.reverse(episodes);
        if (position >= 0 && position < episodes.size()) flag.setPosition(episodes.size() - position - 1);
    }

    private void saveCurrentHistory() {
        // While a web page is searched for the address, and when that found none, the player still has the place of the episode before.
        if (state.getPlayingRequest() == null || !host.canTrackPlaybackProgress() || host.isPlayerEmpty()) historyPolicy.save(currentHistory());
        else saveHistory(false, System.currentTimeMillis(), host.getPlayerPosition(), host.getPlayerDuration());
    }

    public void saveHistory(boolean exit, long time, long position, long duration) {
        History history = exit ? historyForExit() : currentHistory();
        if (host.isLivePlayback()) historyPolicy.saveVisit(history, exit, time);
        else if (hasBegun(history)) historyPolicy.saveProgress(history, exit, time, position, duration);
        else historyPolicy.save(history, exit);
    }

    /** A film tells its length before it plays. Until it does, the card of the source its place was brought from stands. */
    private boolean hasBegun(History history) {
        return history == null || !history.isCarried() || state.getPlayingRequest() != null && startedRequest == state.getPlayingRequest();
    }

    public void onTimeChanged(long time, long position, long duration) {
        History history = currentHistory();
        normalizeSkipWindow(history, duration);
        // Gone to by a jump, without being loaded anew.
        if (startedRequest != null && startedRequest == state.getPlayingRequest()) state.goal = null;
        if (hasBegun(history)) historyPolicy.updateProgress(history, time, position, duration);
        if (history == null || !VodSkipPolicy.shouldAdvance(position, duration, history.getLineOpening(), history.getLineEnding())) return;
        // Once per episode: in the last episode's credits there is no next one, and asking every second
        // went on for 5.5 hours on a Xiaomi TV left on it (5,437 vod_episode_move lines, 2026-11-14 log).
        // No playing request: the next episode is already on its way, the old one only still ticking.
        VodPlayRequest playing = state.getPlayingRequest();
        if (playing == null || playing.matches(endingAdvanced)) return;
        // 播完本集停: the credits are played as well.
        if (state.stopAfter) return;
        endingAdvanced = playing;
        nextEpisode(false, true);
    }

    private VodPlayRequest endingAdvanced;

    public long startPositionMs() {
        History history = state.getHistory();
        if (history == null) return C.TIME_UNSET;
        long duration = history.getDuration() > 0 ? history.getDuration() : host.getPlayerDuration();
        normalizeSkipWindow(history, duration);
        return VodSkipPolicy.startPosition(history.getPosition(), history.getLineOpening(), history.getLineEnding(), duration);
    }

    private History currentHistory() {
        History history = state.getHistory();
        if (history != null) lastHistory = history;
        return history;
    }

    private History historyForExit() {
        History history = currentHistory();
        return history == null ? lastHistory : history;
    }

    public void onPreloadResult(PlaybackResult<VodPlayRequest> preload) {
        if (isConfigChanged()) return;
        preloader.onResult(preload);
    }

    /** The history of the source in hand: between two sources, and with one that does not open, it is that of the one before. */
    private History ownHistory() {
        return state.hasFlags() ? state.getHistory() : null;
    }

    public void setOpening(long opening) {
        History history = ownHistory();
        if (history == null) return;
        VodSkipPolicy.Window window = VodSkipPolicy.normalize(opening, history.getLineEnding(), effectiveDuration(history));
        history.setLineSkip(window.openingMs(), window.endingMs());
    }

    public void setEnding(long ending) {
        History history = ownHistory();
        if (history == null) return;
        VodSkipPolicy.Window window = VodSkipPolicy.normalize(history.getLineOpening(), ending, effectiveDuration(history));
        history.setLineSkip(window.openingMs(), window.endingMs());
    }

    private void normalizeSkipWindow(History history, long duration) {
        if (history == null || duration <= 0 || !history.isSkipLine()) return;
        VodSkipPolicy.Window window = VodSkipPolicy.normalize(history.getOpening(), history.getEnding(), duration);
        if (history.getOpening() != window.openingMs()) history.setOpening(window.openingMs());
        if (history.getEnding() != window.endingMs()) history.setEnding(window.endingMs());
    }

    private long effectiveDuration(History history) {
        long duration = host.getPlayerDuration();
        return duration > 0 ? duration : history.getDuration();
    }

    public void setScale(int scale) {
        if (ownHistory() != null) ownHistory().setScale(scale);
    }

    public void setRevSort(boolean revSort) {
        if (ownHistory() != null) ownHistory().setRevSort(revSort);
    }

    public void setRevPlay(boolean revPlay) {
        if (ownHistory() != null) ownHistory().setRevPlay(revPlay);
    }

    /** said: the source's words, or the app's own (ours), which stand as they are. Returns whether the user has been told. */
    private boolean detailEmpty(String said, boolean ours) {
        // Asked for anew with its lines on the screen (a plugin, RefreshEvent.DETAIL): what is open stays as it is.
        if (state.hasFlags()) {
            drawKept();
            return true;
        }
        settling = null;
        // A source tried in place of a failed one that has nothing either is no reason to close the page: the next one is tried.
        // One picked by hand that says nothing at all had others tried, or left the page empty (2026-12-27, found in review).
        if (!state.isAutoFallback() && (state.isInPlace() || !said.isEmpty() || host.isFromCollect())) {
            boolean gone = isNoTitle(host.getVodId()) || ResourceHealth.isFiltered(state.getResourceRevision(), host.getVodKey(), host.getVodId());
            if (state.isInPlace()) sourceUnopened(said, ours, gone);
            else host.finishVod(ours ? said : VodOpenFailure.leaving(host.getVodName(), said, gone, host.isFromCollect()));
            return true;
        }
        String name = host.getVodName();
        if (name.isEmpty()) {
            host.renderEmptyDetail();
        } else {
            host.renderFallbackName(name);
            host.onDetailFallbackScheduled();
            fallbackPolicy.emptyDetail();
        }
        return false;
    }

    /**
     * A source picked for the title in hand has nothing to play, or the first one on the way back to it. The page closed
     * and took the title with it that the user had been watching (found in review, 2026-12-27). It stays, with the other
     * sources and the one that was left among them; nothing else is tried by itself, as with a line picked by hand.
     */
    private void sourceUnopened(String said, boolean ours, boolean gone) {
        // Of a source tried by itself before: it would empty the page in a moment.
        host.onDetailFallbackCancelled();
        state.setUnopened(true);
        List<Vod> sources = state.getSources();
        String site = VodConfig.get().getSite(host.getVodKey()).getName();
        if (gone) sources.removeIf(this::isInHand);
        if (gone && state.getLeft() != null && isInHand(state.getLeft())) state.setLeft(null, null, null);
        offerLeft();
        // The source left opens on the episode that was watched too: not every one is in its history (one that never began to
        // play, and none at all with 无痕).
        if (state.getCarry() != null) state.setCarry(state.getCarry().forAny());
        boolean others = sources.stream().anyMatch(item -> !isInHand(item));
        DiagnosticLog.write(App.get(), "vod_source_unopened", "gone=" + gone + " left=" + (state.getLeft() != null) + " sources=" + sources.size());
        host.renderUnopened(state.getHistory());
        host.renderQualityVisible(false);
        host.renderFlags(Collections.emptyList());
        host.renderEpisodes(Collections.emptyList());
        host.renderSeasons(List.of(), -1);
        host.renderSources(sources);
        // The film of the source before is still in the player: OK in full screen would have gone on with it below the words.
        host.stopPlaybackForRefresh();
        host.resetPlaybackForError(ours ? said : VodOpenFailure.staying(site, said, gone, others));
    }

    /** Also once more sources have been found: they are put in order anew, and one that failed before is taken out. */
    void offerLeft() {
        if (!state.isUnopened()) return;
        state.offerLeft(dataSource.configUrl(), state.getLeft() != null && isInHand(state.getLeft()));
    }

    /** A source picked for the title has nothing to play, and the page waits for another pick. */
    public boolean isUnopened() {
        return state.isUnopened();
    }

    /** Its lines are here: before that there is nothing to add to the favourites, and it may turn out not to open. */
    public boolean isOpened() {
        return state.hasFlags() && state.getHistory() != null;
    }

    /** The user pulls such a page down: the same source is asked once more. */
    public void reopen() {
        // Under the same key there can be another title in the configuration in use now.
        if (isConfigReplaced()) {
            sayConfigReplaced();
            return;
        }
        host.onPlaybackRequested();
        requestDetail();
    }

    private static boolean isNoTitle(String id) {
        return id.isEmpty() || id.startsWith(SEARCH_PREFIX);
    }

    private boolean isInHand(Vod item) {
        return item.getSiteKey().equals(host.getVodKey()) && item.getId().equals(host.getVodId());
    }

    /** The title as this source has it, to be found among the others when the next one does not open. */
    private void leaveSource() {
        if (!state.hasFlags() || SiteApi.PUSH.equals(host.getVodKey())) return;
        state.setLeft(inHand(VodPlaybackState.LEFT_REMARK), inHand(""), state.getDetailConfig());
    }

    private Vod inHand(String remarks) {
        Vod item = new Vod();
        item.setId(host.getVodId());
        item.setName(host.getVodName());
        item.setPic(host.getVodPic());
        item.setSite(com.fongmi.android.tv.bean.Site.get(host.getVodKey(), VodConfig.get().getSite(host.getVodKey()).getName()));
        item.setRemarks(remarks);
        return item;
    }

    // The lines there were when the detail in hand came.
    private List<Flag> standing = List.of();
    // This page has drawn the title.
    private boolean drawn;

    /** A page made anew (another font size) is given the last answer again. When that was of no use, it shows what there was before. */
    private void drawKept() {
        if (!drawn && state.hasFlags() && state.getDetail() != null) detailLoaded(state.getDetail());
    }

    private void detailLoaded(Vod item) {
        VodPlayRequest activeRequest = state.getActiveRequest();
        boolean linked = seasons.isLinked();
        History history = applyDetail(item);
        if (state.hasFlags()) restoreDetail(activeRequest, history);
        else fallbackPolicy.emptyFlag();
        // A season that follows, or was picked in the row, goes on without a question.
        if (activeRequest == null && !linked) askElsewhere(history);
        else if (state.elsewhere != null) showElsewhere();
    }

    private History applyDetail(Vod item) {
        item.checkPic(host.getVodPic());
        item.checkName(host.getVodName());
        seasons.nameOf(item);
        state.setUnopened(false);
        List<Flag> flags = item.getFlags();
        standing = List.copyOf(state.getFlags());
        DriveLogins.prefer(flags);
        state.clearFailedLines();
        // A source tried in place of a failed one meets the same drives: what they need is kept.
        if (!state.isAutoFallback()) state.clearLoginNeeded();
        // Of the title opened, not of a source tried in its place; one picked by hand that tells none takes none away.
        if (state.getYear().isEmpty() || !state.isAutoFallback() && !(state.isPickedSource() && item.getYear().isEmpty())) state.setYear(item.getYear());
        state.setFlags(flags);
        // Watched to its end before, it would be over at once and lead on to the season after it, or back to where the user came from.
        boolean again = seasons.takeLinked() && historyPolicy.isWatched(host.getHistoryKey(), getConfigId(), item);
        History history = historyPolicy.findOrCreate(host.getHistoryKey(), getConfigId(), host.getVodMark(), item);
        if (again) historyPolicy.startOver(history, item);
        if (!state.isInPlace()) state.setDramas(historyPolicy.dramasOf(host.getHistoryKey(), getConfigId(), history.getVodName()));
        carried = applyCarry(history);
        if (state.isInPlace()) state.setDramas(dramas());
        state.setHistory(history);
        lastHistory = history;
        state.setDetail(item);
        drawn = true;
        host.renderDetail(item, history);
        host.renderFlags(flags);
        host.renderHistory(history);
        host.onDetailFallbackCancelled();
        // The way back was for a source that did not open. On another one's page it named the wrong source, or the one playing.
        if (state.unmarkLeft()) host.renderSources(state.getSources());
        seasons.opened(item);
        return history;
    }

    private void restoreDetail(VodPlayRequest activeRequest, History history) {
        boolean restored = restorePlaybackSelection(activeRequest);
        // The place just chosen is in no row yet, nor is its episode, which has another address by now when it was not found.
        if (activeRequest != null && state.goal != null && (!restored || state.goal.episode().equals(state.getEpisode().getName()))) {
            if (!restored) history.setVodRemarks(state.goal.episode());
            history.setPosition(state.goal.position());
            history.setDuration(state.goal.duration());
        }
        if (restored) {
            publishPlaybackMetadata(state.getEpisode());
        } else if (missingHere(history)) {
            episodeMissing(history);
            // Another source was at hand and is being asked: its lines are not there yet, and these are gone (2026-12-27, found in review).
            if (!state.hasFlags()) return;
        } else {
            selectFlag(entryFlag(history), true);
            // Only here: a source found lacking above may already have started the return to the first
            // one, and this detail is not the one it is waiting for.
            if (settling != null) settled();
        }
        if (history.isRevSort()) {
            // The very lines of the page before (drawKept, or its last answer again) stand the other way round already.
            for (Flag flag : state.getFlags()) if (standing.stream().noneMatch(item -> item == flag)) reverseEpisodes(flag);
            host.renderReverseEpisodes(state.getFlag().getEpisodes(), true);
        }
        if (state.getPlayingRequest() != null && !host.hasPlaybackSession()) requestSelectedEpisode();
    }

    // The history in hand was the user's own (opened from history) or carried from the source before.
    private boolean carried;

    private boolean wants(History history) {
        return carried || history.getPosition() > 0 || history.getDuration() > 0;
    }

    /** Opened for an episode no line of this source has: look for it in other sources (not when the user picked this source). */
    private boolean missingHere(History history) {
        if (state.isPickedSource() || !wants(history) || !host.isSiteChangeable()) return false;
        for (Flag flag : state.getFlags()) if (!flag.lacks(history.getVodRemarks())) return false;
        return true;
    }

    private void episodeMissing(History history) {
        Flag entry = DriveLogins.entry(state.getFlags(), findFlag(history.getFlag()));
        for (Flag flag : state.getFlags()) flag.setSelected(entry);
        host.renderFlagSelection(entry);
        host.renderEpisodes(entry.getEpisodes());
        int number = Util.getNumber(history.getVodRemarks());
        DiagnosticLog.write(App.get(), "vod_episode_missing", "number=" + number + " lines=" + state.getFlags().size() + " carried=" + carried);
        host.resetPlaybackForError("本片源没有第" + number + "集，正在查找其他片源");
        state.setCarry(Carry.of(history));
        if (origin == null) origin = new Origin(host.getVodKey(), host.getVodId(), host.getVodName(), host.getVodPic(), state.getCarry(), state.getDetailConfig());
        fallbackPolicy.episodeMissing();
    }

    private Flag entryFlag(History history) {
        Flag saved = findFlag(history.getFlag());
        Flag entry = DriveLogins.entry(state.getFlags(), saved);
        // Why this line: a TV's log showed the saved drive passed over for another and could not say which rule did it.
        String why = saved == null ? (history.getVodFlag().isEmpty() ? "first" : "gone") : entry == saved ? "saved" : "scanned";
        // The episode wanted is on another line of this source: open that one (scanned drives keep their order).
        if (wants(history) && entry.lacks(history.getVodRemarks()))
            for (Flag flag : state.getFlags()) if (!flag.lacks(history.getVodRemarks()) && !state.needsLogin(flag)) { entry = flag; why = "episode"; break; }
        // A source tried in place of a failed one: start on a line whose drive was not just refused.
        if (state.needsLogin(entry)) for (Flag flag : state.getFlags()) if (!state.needsLogin(flag)) { entry = flag; why = "login"; break; }
        DiagnosticLog.write(App.get(), "vod_lines", "lines=" + DriveLogins.describe(state.getFlags()) + " saved=" + DriveLogins.family(history.getVodFlag()) + " open=" + DriveLogins.family(entry.getFlag()) + " why=" + why);
        return entry;
    }

    private boolean restorePlaybackSelection(VodPlayRequest request) {
        Flag flag = state.findFlag(host.getVodKey(), request);
        Episode episode = state.findEpisode(host.getVodKey(), flag, request);
        if (flag == null || episode == null) return false;
        for (Flag item : state.getFlags()) item.setSelected(flag);
        for (Flag item : state.getFlags()) item.toggle(item == flag, episode);
        historyPolicy.updateEpisode(state.getHistory(), flag, episode);
        host.renderFlagSelection(flag);
        host.renderEpisodes(flag.getEpisodes());
        host.renderEpisodeSelection(episode);
        host.renderQualityVisible(state.getQuality().getUrl().isMulti());
        return true;
    }

    private void requestPlayer(Flag flag, Episode episode) {
        forgetFailure();
        historyPolicy.updateEpisode(state.getHistory(), flag, episode);
        state.setPendingRequest(VodPlayRequest.create(host.getVodKey(), flag, episode));
        publishPlaybackMetadata(episode);
        host.awaitDanmaku(state.getHistory(), episode);
        if (isConfigChanged()) addressOutdated();
        else askAddress();
        if (isAddressAwaited()) host.onPlaybackRequested();
    }

    private void askAddress() {
        addressAskedAt = clock.getAsLong();
        dataSource.playerContent(state.getPendingRequest());
    }

    private Episode findEpisode(VodPlayRequest request) {
        return state.findEpisode(host.getVodKey(), request);
    }

    private MediaMetadata publishPlaybackMetadata(Episode episode) {
        MediaMetadata metadata = metadata(episode);
        state.setPlaybackMetadata(metadata);
        host.renderPlaybackMetadata(metadata);
        return metadata;
    }

    MediaMetadata metadata(Episode episode) {
        return VodPlaybackMedia.metadata(state.getHistory(), episode);
    }

    private void seamless(Flag flag) {
        History history = state.getHistory();
        // Another source can call its episodes anything (正片 there, 国语版 and 粤语版 here): then the first one, not none.
        Episode episode = history == null ? null : flag.closest(history.getVodRemarks(), host.getVodMark().isEmpty() && !carried);
        host.renderQualityVisible(episode != null && episode.isSelected() && state.getQuality().getUrl().isMulti());
        if (episode == null || episode.isSelected()) return;
        // The time reached belongs to the episode the history still names.
        saveCurrentHistory();
        String watched = history.getVodRemarks();
        boolean other = flag.getEpisodes().size() > 1 ? episode.getScore(watched, Util.getNumber(watched)) == 0 : Elsewhere.areTwo(episode.getName(), watched);
        // A different episode has nothing to do with the time saved for the one that is gone.
        if (other) {
            state.places.leave(history);
            state.goal = null;
            dropStopAfter();
            history.setPosition(C.TIME_UNSET);
            history.setDuration(C.TIME_UNSET);
            // Nor with the row it was brought from: it can be a remake with fewer episodes, picked by hand. Still this
            // source has not played, and its own older row is not where the next one goes on from.
            if (history.isCarried()) history.carriedFrom("");
        }
        // The same one keeps the place that was chosen for it.
        if (state.goal != null) state.goal = state.goal.under(episode.getName());
        history.setVodRemarks(episode.getName());
        select(episode);
        host.renderEpisodeSelection(episode);
        playEpisode(episode);
    }

    private void mergeFlag(Flag activated, Flag item) {
        Flag target = findFlag(item);
        if (target == null) {
            state.getFlags().add(item);
        } else {
            target.mergeEpisodes(item.getEpisodes(), state.getHistory() != null && state.getHistory().isRevSort());
            if (target.equals(activated)) host.renderEpisodes(target.getEpisodes());
        }
    }

    private Flag resolveFlag(Flag item) {
        Flag flag = findFlag(item);
        if (flag != null) return flag;
        return state.getFlags().get(0);
    }

    private Flag findFlag(Flag item) {
        if (item != null) for (Flag flag : state.getFlags()) if (flag.equals(item)) return flag;
        return null;
    }

    /**
     * No answer to the request in hand: an older one's, or for a page that closes. Nothing comes of it. Any other is one,
     * whichever line it names (2026-12-23, found in review: 夸克 for what was asked as 夸克1 was dropped and the spinner
     * stayed for good). The request says which line was asked; the name in the answer is for its parser (Result.isUseParse).
     */
    private boolean cannotApply(PlaybackResult<VodPlayRequest> playback) {
        VodPlayRequest pending = state.getPendingRequest();
        VodPlayRequest request = playback.request();
        if (host.isHostFinishing() || pending == null || request == null) return true;
        return pending != request || findEpisode(request) == null;
    }
}
