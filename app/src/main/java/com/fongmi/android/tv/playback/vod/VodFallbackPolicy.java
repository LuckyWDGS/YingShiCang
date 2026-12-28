package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.resource.ResourceHealth;
import com.fongmi.android.tv.search.LastSources;
import com.fongmi.android.tv.search.SearchResultRanker;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

class VodFallbackPolicy {

    private final VodPlaybackController controller;
    private final VodPlaybackState state;
    private final VodPlaybackHost host;
    private final VodDataSource dataSource;

    VodFallbackPolicy(VodPlaybackController controller, VodPlaybackState state, VodPlaybackHost host, VodDataSource dataSource) {
        this.controller = controller;
        this.state = state;
        this.host = host;
        this.dataSource = dataSource;
    }

    void playbackError() {
        fallbackToNextLineOrSource();
    }

    void emptyFlag() {
        fallbackToNextLineOrSource();
    }

    void emptyDetail() {
        fallbackToNextSource(false);
    }

    /** This source has no line with the episode wanted (user 2026-11-14: find 第20集 elsewhere, not 第1集 here). */
    void episodeMissing() {
        fallbackToNextSource(false);
    }

    void manualSwitchSource() {
        fallbackToNextSource(true);
    }

    void search(String keyword, boolean autoFallback) {
        state.getSources().clear();
        state.setFallbackSearchStarted(autoFallback);
        state.setSearchKeyword(keyword);
        state.setAutoFallback(autoFallback);
        state.setSelectFirstSource(autoFallback);
        state.setSearchFinished(false);
        state.setSearchConfig(dataSource.configUrl());
        host.onSearchStarted(keyword);
        dataSource.searchContent(getSearchableSites(), keyword, true);
    }

    void onSearchResult(Result result) {
        // One waited for is tried all the same: its detail tells, and the search is made anew (searchFinished).
        if (result == null || isForeign() && !state.isSelectFirstSource()) return;
        List<Vod> items = new ArrayList<>(result.getList());
        items.removeIf(this::mismatch);
        state.getSources().removeIf(this::mismatch);
        state.appendSources(items);
        controller.offerLeft();
        if (state.isSelectFirstSource() && hasReadySource()) nextSource();
        else host.renderSources(state.getSources());
        // Tells the page that another one is on its way. For a namesake alone, which is not taken by itself, it waited for good.
        if (items.stream().allMatch(controller::isOtherDrama)) return;
        host.onSearchResult();
    }

    /** For a page made anew over the kept state (the font size changed): the page before it has taken these from the queue. */
    void showSources() {
        // Those of another configuration cannot be opened in this one: a key can stand for another source there.
        if (state.hasSources() && !isForeign()) host.renderSources(state.getSources());
    }

    /** The candidates are of a configuration that is no longer in use. */
    private boolean isForeign() {
        return state.isSearchOutdated() && isSearchReplaced();
    }

    /** At the press on one of them: they leave the page, and nothing is asked. */
    boolean dropForeign() {
        if (!state.hasSources() || !isForeign()) return false;
        state.getSources().clear();
        host.renderSources(state.getSources());
        return true;
    }

    /**
     * Every source has answered. Still waiting for one to try: there is none. Or a configuration loaded meanwhile cut the
     * search short: the sources there now are asked, by title any will do. It used to end without a word, and
     * 正在查找其他片源 stayed for good (2026-12-23, found in review).
     */
    void searchFinished() {
        boolean waiting = state.isSelectFirstSource();
        if (state.isSearchOutdated()) {
            if (!waiting) return; // Made up for when another source is needed (fallbackToNextSource).
            DiagnosticLog.write(App.get(), "vod_config_changed", "for=search replaced=" + isSearchReplaced());
            search(state.getSearchKeyword(), true);
            return;
        }
        state.setSearchFinished(true);
        if (!waiting) return;
        if (candidate() != null) nextSource();
        else exhausted();
    }

    /** Whether there is one to try now: a source that comes last (Bilibili) waits until all the others have answered. */
    private boolean hasReadySource() {
        Vod item = candidate();
        return item != null && (state.isSearchFinished() || !LastSources.isLast(item.getSite()));
    }

    /** The first the app may go on with by itself; another 短剧 of the name stays in the list for the user to pick. */
    private Vod candidate() {
        return state.getSources().stream().filter(item -> !controller.isOtherDrama(item)).findFirst().orElse(null);
    }

    private boolean isSearchReplaced() {
        return !Objects.equals(state.getSearchConfig(), dataSource.configUrl());
    }

    /** What another configuration's sources found is of no use, and a search from before the load has no later batch to wait for. */
    private void forgetOutdatedSearch() {
        if (!state.isSearchOutdated()) return;
        if (isSearchReplaced()) state.getSources().clear();
        state.setFallbackSearchStarted(false);
    }

    private void exhausted() {
        state.setSelectFirstSource(false);
        controller.sourcesExhausted();
    }

    private void fallbackToNextLineOrSource() {
        if (!host.isSiteChangeable()) return;
        if (fallbackToNextLine()) return;
        fallbackToNextSource(false);
    }

    private boolean fallbackToNextLine() {
        List<Flag> flags = state.getFlags();
        if (flags.isEmpty()) return false;
        int position = state.getFlagPosition();
        state.addFailedLine(flags.get(position));
        String episode = state.getHistory() == null ? "" : state.getHistory().getVodRemarks();
        // The line opened need not be the first, so go round: every line gets its turn once. A line that
        // clearly lacks the episode being watched is passed over; another source may have it (user
        // 2026-11-14: rather 第20集 from another source than another episode here).
        for (int i = 1; i < flags.size(); i++) {
            Flag flag = flags.get((position + i) % flags.size());
            if (state.hasFailedLine(flag) || state.needsLogin(flag) || flag.lacks(episode)) continue;
            host.showSwitchLine(flag, controller.switchReason());
            controller.fallbackFlag(flag);
            return true;
        }
        return false;
    }

    private void fallbackToNextSource(boolean force) {
        if (!force) state.addFailedId(host.getVodKey(), host.getVodId());
        forgetOutdatedSearch();
        // Once a source was picked by hand the list holds whatever has the name in its title: by itself only the same film is taken.
        if (!force) state.setAutoFallback(true);
        state.getSources().removeIf(this::mismatch);
        if (hasReadySource() || force && candidate() != null) nextSource();
        else if (!state.hasFallbackSearchStarted() || force) search(host.getVodName(), true);
        else if (state.isSearchFinished()) exhausted();
        else state.setSelectFirstSource(true); // Wait for later batches; never start a search loop.
    }

    private void nextSource() {
        Vod item = candidate();
        if (item == null) return;
        state.removeSource(item);
        host.renderSources(state.getSources());
        host.showSwitchSource(item, controller.switchReason());
        state.setSelectFirstSource(false);
        controller.fallbackSource(item);
    }

    private List<Site> getSearchableSites() {
        List<Site> sites = new ArrayList<>();
        for (Site site : VodConfig.get().getSites()) if (isPass(site)) sites.add(site);
        return sites;
    }

    private boolean isPass(Site item) {
        if (state.isAutoFallback() && !item.isChangeable()) return false;
        return item.isSearchable();
    }

    private boolean mismatch(Vod item) {
        if (!ResourceHealth.isSearchCard(item)) return true;
        if (host.getVodKey().equals(item.getSiteKey()) && host.getVodId().equals(item.getId())) return true;
        if (state.hasFailedId(item.getSiteKey(), item.getId())) return true;
        if (ResourceHealth.isFiltered(VodConfig.getDiscoveryRevision(), item.getSiteKey(), item.getId())) return true;
        // 第四季, 第4季 and 4 are the same season and a quality mark is no part of the title: compared to the letter, a
        // title found under one spelling had none of its other sources tried (2026-12-26, found in review).
        if (state.isAutoFallback()) return !SearchResultRanker.sameWork(item.getName(), item.getYear(), state.getSearchKeyword(), state.getYear());
        return !item.getName().contains(state.getSearchKeyword()) && SearchResultRanker.titleRank(item.getName(), state.getSearchKeyword()) > 2;
    }
}
