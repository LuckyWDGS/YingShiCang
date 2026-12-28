package com.fongmi.android.tv.playback.vod;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaMetadata;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.search.LastSources;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public class VodPlaybackState {

    private final Set<SourceId> failedSources;
    private final Set<String> failedLines;
    // Both of the title that is open, also on a page made anew (another font size).
    final LeftPlaces places = new LeftPlaces();
    // 播完本集停 (user 2026-12-28): the episode in hand is the last one for now.
    boolean stopAfter;
    private final java.util.Map<String, com.fongmi.android.tv.cloudlogin.DriveLogins.LoginNeeded> loginNeeded = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, com.fongmi.android.tv.cloudlogin.LoginWay> loginWays = new java.util.HashMap<>();
    private final List<Vod> sources;
    private final List<Flag> flags;
    private VodPlayRequest pendingRequest;
    private VodPlayRequest playingRequest;
    private MediaMetadata playbackMetadata;
    private VodPlayRequest preloadRequest;
    private Result preloadResult;
    private Result quality;
    private History history;
    private String detailKey;
    private String detailId;
    private String detailConfig;
    private Integer detailConfigId;
    private long resourceRevision;
    private String searchKeyword;
    private int qualityPosition;
    private boolean selectFirstSource;
    private boolean autoFallback;
    private boolean useParse;
    private boolean fallbackSearchStarted;
    private boolean searchFinished;
    private String searchConfig;
    private String year;
    private long searchRevision;
    // What a change of source leaves behind. Here and not with the page: made anew (another font size) it closed over a
    // source that did not open, or waited for a retry that nobody made any more (2026-12-27, found in review).
    private Carry carry;
    // The 短剧 that another source goes on with, by their histories' keys, one of each source of those (SameName.dramasOf).
    // Null until it matters.
    private List<String> dramas;
    private boolean inPlace;
    private boolean unopened;
    private Vod left;
    private Vod leftPlain;
    // The card that now says 刚才的片源, and what it was before. By the object: a source can call its own card anything.
    private Vod offered;
    private Vod marked;
    private String leftConfig;
    private VodPlayRequest pausedRetry;
    private String switchReason = "";
    // The title as it was last drawn: what a page made anew has to show when the last answer is one that was of no use.
    private Vod detail;
    private boolean pickedSource;
    // The line the user picked by hand, by name. It is retried in place and its failure is shown; the app
    // does not move on to another line or source from it (user 2026-11-28: picking a line and watching the
    // app go through the others was the worst part). Kept until another line, another source or another title.
    private String pickedLine;
    // A failing line is retried in place (address fetched again, position kept) before the next line;
    // a short stall used to switch lines at once (user 2026-10-31).
    private final VodRetryBudget retries = new VodRetryBudget();

    /**
     * The episode being watched when the source was changed, and the history it came from (key; empty: for any). from: the
     * one of the source it was really watched on, which can lie several back.
     */
    record Carry(String key, String from, String flag, String remarks, long position, long duration) {
        static Carry of(History history) {
            return new Carry(history.isCarried() ? "" : history.getKey(), history.placeKey(), history.getVodFlag(), history.getVodRemarks(), history.getPosition(), history.getDuration());
        }

        Carry forAny() {
            return new Carry("", from, flag, remarks, position, duration);
        }
    }

    /**
     * The episode the user goes back to, goes on with (接着看) or begins anew (从头看), and from where, TIME_UNSET being its
     * beginning. Until it plays this counts, whichever line or source it comes from, and not what a source says of its own
     * (0 with every address). Here and not in the controller: a page made anew goes on with it.
     */
    record Goal(String episode, long position, long duration) {

        Goal under(String name) {
            return new Goal(name, position, duration);
        }
    }

    Goal goal;
    // Asked of the user and not answered yet.
    Elsewhere.Place elsewhere;

    public VodPlaybackState() {
        this.failedSources = new HashSet<>();
        this.failedLines = new HashSet<>();
        this.sources = new ArrayList<>();
        this.flags = new ArrayList<>();
        this.quality = Result.empty();
        this.detailKey = "";
        this.detailId = "";
        this.searchKeyword = "";
    }

    public void reset() {
        places.clear();
        goal = null;
        elsewhere = null;
        stopAfter = false;
        failedSources.clear();
        failedLines.clear();
        loginNeeded.clear();
        sources.clear();
        flags.clear();
        clearPlayRequest();
        playbackMetadata = null;
        clearPreload();
        quality = Result.empty();
        history = null;
        detailKey = "";
        detailId = "";
        searchKeyword = "";
        year = "";
        qualityPosition = 0;
        selectFirstSource = false;
        autoFallback = false;
        useParse = false;
        fallbackSearchStarted = false;
        searchFinished = false;
        carry = null;
        dramas = null;
        inPlace = unopened = false;
        left = leftPlain = offered = marked = null;
        leftConfig = null;
        pausedRetry = null;
        switchReason = "";
        detail = null;
        pickedSource = false;
        pickedLine = null;
        retries.reset();
    }

    Carry getCarry() { return carry; }
    void setCarry(@Nullable Carry value) { carry = value; }

    @Nullable
    List<String> getDramas() { return dramas; }
    void setDramas(List<String> value) { dramas = value; }

    /** The page has shown the title from another source before the one in hand. */
    boolean isInPlace() { return inPlace; }
    void setInPlace(boolean value) { inPlace = value; }

    /** The source in hand was picked for the title and has nothing to play: the page has no title of its own until the next one. */
    boolean isUnopened() { return unopened; }
    void setUnopened(boolean value) { unopened = value; }

    static final String LEFT_REMARK = "刚才的片源";

    /** The source a pick has left, as a card among the others and as one that says nothing, and the configuration it is of. */
    void setLeft(@Nullable Vod value, @Nullable Vod plain, @Nullable String config) {
        left = value;
        leftPlain = plain;
        leftConfig = config;
    }

    Vod getLeft() { return left; }

    /** It stands first and says what it is, unless it is the one in hand. The card that did so before says again what it said. */
    void offerLeft(String config, boolean inHand) {
        unmarkLeft();
        // Of another configuration its key can stand for another source.
        if (left == null || inHand || !Objects.equals(leftConfig, config)) return;
        marked = sources.stream().filter(item -> isSame(item, left)).findFirst().orElse(leftPlain);
        sources.removeIf(item -> isSame(item, left));
        sources.add(0, offered = left);
    }

    /** The card says again what it said. Another object: the list tells a changed card by that. Returns whether there was one. */
    boolean unmarkLeft() {
        Vod card = offered;
        offered = null;
        for (int i = 0; card != null && i < sources.size(); i++) {
            if (sources.get(i) != card) continue;
            sources.set(i, marked);
            // One that comes last (Bilibili) stood first only to be found again.
            sources.sort(LastSources.ORDER);
            return true;
        }
        return false;
    }

    @Nullable
    Vod getDetail() { return detail; }
    void setDetail(@Nullable Vod value) { detail = value; }

    boolean isPickedSource() { return pickedSource; }
    void setPickedSource(boolean value) { pickedSource = value; }

    @Nullable
    String getPickedLine() { return pickedLine; }
    void setPickedLine(@Nullable String value) { pickedLine = value; }

    VodRetryBudget getRetries() { return retries; }

    static boolean isSame(Vod one, Vod other) {
        return one.getSiteKey().equals(other.getSiteKey()) && one.getId().equals(other.getId());
    }

    VodPlayRequest getPausedRetry() { return pausedRetry; }
    void setPausedRetry(@Nullable VodPlayRequest value) { pausedRetry = value; }

    /** Why the line in hand is left, while another is chosen for it or looked for. */
    String getSwitchReason() { return switchReason; }
    void setSwitchReason(String value) { switchReason = value; }

    void addFailedLine(Flag flag) {
        failedLines.add(flag.getFlag());
    }

    boolean hasFailedLine(Flag flag) {
        return failedLines.contains(flag.getFlag());
    }

    void clearFailedLines() {
        failedLines.clear();
    }

    /** True the first time this drive is refused for want of a login. The last one refused is the last here: its words are shown. */
    boolean addLoginNeeded(com.fongmi.android.tv.cloudlogin.DriveLogins.LoginNeeded login, com.fongmi.android.tv.cloudlogin.LoginWay way) {
        boolean first = loginNeeded.remove(login.family()) == null;
        loginNeeded.put(login.family(), login);
        // Of the source that refused it: a source tried after that one has another place, or none.
        loginWays.put(login.family(), way);
        return first;
    }

    /** A line of a drive the source already refused for want of a login; asking again cannot help. */
    boolean needsLogin(Flag flag) {
        return loginNeeded.containsKey(com.fongmi.android.tv.cloudlogin.DriveLogins.family(flag.getFlag()));
    }

    java.util.Collection<com.fongmi.android.tv.cloudlogin.DriveLogins.LoginNeeded> getLoginNeeded() {
        return loginNeeded.values();
    }

    com.fongmi.android.tv.cloudlogin.LoginWay getLoginWay() {
        return com.fongmi.android.tv.cloudlogin.DriveLogins.loginWay(loginNeeded.values(), loginWays);
    }

    void loggedIn(String flag) {
        loginNeeded.remove(com.fongmi.android.tv.cloudlogin.DriveLogins.family(flag));
    }

    void clearLoginNeeded() {
        loginNeeded.clear();
    }

    void addFailedId(String key, String id) {
        if (key != null && !key.isEmpty() && id != null && !id.isEmpty()) failedSources.add(new SourceId(key, id));
    }

    boolean hasFailedId(String key, String id) {
        return key != null && id != null && failedSources.contains(new SourceId(key, id));
    }

    List<Vod> getSources() {
        return sources;
    }

    void appendSources(List<Vod> items) {
        for (Vod item : items) if (sources.stream().noneMatch(existing ->
                existing.getSiteKey().equals(item.getSiteKey()) && existing.getId().equals(item.getId()))) sources.add(item);
        sources.sort(LastSources.ORDER);
    }

    boolean hasFallbackSearchStarted() { return fallbackSearchStarted; }
    void setFallbackSearchStarted(boolean value) { fallbackSearchStarted = value; }

    /** Every source has answered the search for other sources: no later batch is coming. */
    boolean isSearchFinished() { return searchFinished; }
    void setSearchFinished(boolean value) { searchFinished = value; }

    /** The search asks the sources of this configuration, as it is now. */
    void setSearchConfig(String config) {
        searchConfig = config;
        searchRevision = com.fongmi.android.tv.api.config.VodConfig.getDiscoveryRevision();
    }

    String getSearchConfig() { return searchConfig; }

    /** A configuration was loaded since the search began: under way then, it was cut short, and no later batch comes. */
    boolean isSearchOutdated() { return searchRevision != com.fongmi.android.tv.api.config.VodConfig.getDiscoveryRevision(); }

    void removeSource(Vod item) {
        sources.removeIf(source -> source == item);
    }

    Vod removeFirstSource() {
        return sources.remove(0);
    }

    boolean hasSources() {
        return !sources.isEmpty();
    }

    List<Flag> getFlags() {
        return flags;
    }

    void setFlags(List<Flag> items) {
        flags.clear();
        flags.addAll(items);
    }

    boolean hasFlags() {
        return !flags.isEmpty();
    }

    int getFlagPosition() {
        for (int i = 0; i < flags.size(); i++) if (flags.get(i).isSelected()) return i;
        return 0;
    }

    Flag getFlag() {
        return flags.get(getFlagPosition());
    }

    Episode getEpisode() {
        Flag flag = getFlag();
        int position = flag.getPosition();
        return flag.getEpisodes().get(position >= 0 && position < flag.getEpisodes().size() ? position : 0);
    }

    boolean hasEpisode() {
        return hasFlags() && !getFlag().getEpisodes().isEmpty();
    }

    Episode getRelativeEpisode(int offset) {
        List<Episode> episodes = getFlag().getEpisodes();
        int from = getFlag().getPosition();
        int position = Math.clamp(from + offset, 0, episodes.size() - 1);
        if (from < 0 || from >= episodes.size()) return episodes.get(position);
        // A drive share can hold the same episode twice under one name (two folders): stepping onto the
        // copy looked like 下一集 did nothing, the same number at the same time (user 2026-11-05).
        for (int i = from + offset; i >= 0 && i < episodes.size(); i += offset) if (!episodes.get(i).matchesName(episodes.get(from))) return episodes.get(i);
        return episodes.get(position);
    }

    @Nullable
    Episode findEpisode(String key, VodPlayRequest request) {
        if (request == null) return null;
        return flags.stream().map(flag -> findEpisode(key, flag, request)).filter(Objects::nonNull).findFirst().orElse(null);
    }

    @Nullable
    Episode findEpisode(String key, Flag flag, VodPlayRequest request) {
        if (flag == null || request == null) return null;
        return flag.getEpisodes().stream().filter(episode -> request.matches(key, flag, episode)).findFirst().orElse(null);
    }

    @Nullable
    Flag findFlag(String key, VodPlayRequest request) {
        if (request == null) return null;
        return flags.stream().filter(flag -> findEpisode(key, flag, request) != null).findFirst().orElse(null);
    }

    Result getQuality() {
        return quality;
    }

    void setQuality(Result quality) {
        this.quality = quality;
    }

    int getQualityPosition() {
        return qualityPosition;
    }

    void setQualityPosition(int qualityPosition) {
        this.qualityPosition = qualityPosition;
    }

    History getHistory() {
        return history;
    }

    void setHistory(History history) {
        this.history = history;
    }

    boolean isDetailRequested(String key, String id) {
        return detailKey.equals(key) && detailId.equals(id);
    }

    void setDetailRequest(String key, String id, String config, int configId) {
        detailKey = key == null ? "" : key;
        detailId = id == null ? "" : id;
        detailConfig = config;
        // Asked for anew with its lines on screen, it stays of the configuration it was opened from, and its film with it.
        if (detailConfigId == null || flags.isEmpty()) detailConfigId = configId;
        useCurrentRevision();
    }

    /** What is asked for from now on belongs to the configuration as it is now. */
    void useCurrentRevision() {
        resourceRevision = com.fongmi.android.tv.api.config.VodConfig.getDiscoveryRevision();
    }

    long getResourceRevision() { return resourceRevision; }

    /** The address of the configuration the detail was asked for under. */
    String getDetailConfig() { return detailConfig; }

    /**
     * Its number; null until the page's title, or the source just opened, has been asked for. reset() leaves it: Android 10
     * and later clear the view model before the page's own onDestroy, where the film is still the page's to stop and save.
     */
    @Nullable
    Integer getDetailConfigId() { return detailConfigId; }

    void clearDetailConfigId() { detailConfigId = null; }

    VodPlayRequest getPendingRequest() {
        return pendingRequest;
    }

    void setPendingRequest(VodPlayRequest pendingRequest) {
        this.pendingRequest = pendingRequest;
        this.playingRequest = null;
    }

    VodPlayRequest getPlayingRequest() {
        return playingRequest;
    }

    void setPlayingRequest(VodPlayRequest playingRequest) {
        this.playingRequest = playingRequest;
        this.pendingRequest = null;
    }

    @Nullable
    VodPlayRequest getActiveRequest() {
        return pendingRequest != null ? pendingRequest : playingRequest;
    }

    void clearPlayRequest() {
        pendingRequest = null;
        playingRequest = null;
    }

    @Nullable
    VodPlayRequest getPreloadRequest() {
        return preloadRequest;
    }

    @Nullable
    Result getPreloadResult() {
        return preloadResult;
    }

    void beginPreload(VodPlayRequest request) {
        preloadRequest = request;
        preloadResult = null;
    }

    void completePreload(Result result) {
        preloadResult = result;
    }

    @Nullable
    Result consumePreload(String key, Flag flag, Episode episode) {
        if (preloadRequest == null || preloadResult == null || !preloadRequest.matches(key, flag, episode)) return null;
        Result result = preloadResult;
        clearPreload();
        return result;
    }

    void clearPreload() {
        preloadRequest = null;
        preloadResult = null;
    }

    @Nullable
    MediaMetadata getPlaybackMetadata() {
        return playbackMetadata;
    }

    void setPlaybackMetadata(MediaMetadata playbackMetadata) {
        this.playbackMetadata = playbackMetadata;
    }

    boolean isSelectFirstSource() {
        return selectFirstSource;
    }

    void setSelectFirstSource(boolean selectFirstSource) {
        this.selectFirstSource = selectFirstSource;
        // Of the change that was waited for: it is made, or called off.
        if (!selectFirstSource) switchReason = "";
    }

    boolean isAutoFallback() {
        return autoFallback;
    }

    void setAutoFallback(boolean autoFallback) {
        this.autoFallback = autoFallback;
    }

    boolean isUseParse() {
        return useParse;
    }

    void setUseParse(boolean useParse) {
        this.useParse = useParse;
    }

    /** Of the title being watched, as its first source has it; empty when none said. */
    String getYear() {
        return year == null ? "" : year;
    }

    void setYear(String year) {
        this.year = year;
    }

    String getSearchKeyword() {
        return searchKeyword == null ? "" : searchKeyword;
    }

    void setSearchKeyword(String searchKeyword) {
        this.searchKeyword = searchKeyword == null ? "" : searchKeyword;
    }

    private record SourceId(String key, String id) {
    }
}
