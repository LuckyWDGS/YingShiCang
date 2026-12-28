package com.fongmi.android.tv.follow;

import android.os.SystemClock;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.discovery.AiDramaRunner;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.playback.vod.VodSeasons;
import com.fongmi.android.tv.search.LastSources;
import com.fongmi.android.tv.search.SeasonListing;
import com.fongmi.android.tv.search.SeasonTitles;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.BackgroundThreads;
import com.fongmi.android.tv.utils.BoundedCalls;
import com.fongmi.android.tv.utils.PosterLabel;
import com.fongmi.android.tv.utils.SearchCapacity;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.utils.Prefers;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Looks for new episodes and new seasons of favorites and recently watched series while Home is on screen. The sources
 * are the ones playback needs, so a round starts late, asks one title at a time and stops when Home is left.
 */
public final class FollowChecker {

    private static final String SAVED = "follow_list";
    private static final String SAVED_SEASONS = "follow_seasons";
    private static final long START_DELAY_MS = TimeUnit.SECONDS.toMillis(45);
    // A title on a drive source takes over 20s here: its plugin checks each share in turn.
    private static final long DETAIL_TIMEOUT_MS = TimeUnit.SECONDS.toMillis(35);
    private static final long RECENT_MS = TimeUnit.DAYS.toMillis(30);
    private static final int ROUND_TITLES = 10;
    // The search itself gives up after 15s; a plugin may not notice.
    private static final long SEASONS_TIMEOUT_MS = TimeUnit.SECONDS.toMillis(18);
    private static final int ROUND_SEASONS = 5;
    private static final int ROUND_SEASONS_LOW = 2;
    // More files than a film has versions of itself in a drive.
    private static final int SERIES_EPISODES = 10;
    // No further title after this: Home is the user's.
    private static final long SEASONS_BUDGET_MS = TimeUnit.SECONDS.toMillis(40);

    private static final ExecutorService ROUND = Executors.newSingleThreadExecutor(BackgroundThreads.factory("follow-round"));
    private static final BoundedCalls DETAIL = new BoundedCalls(1, BackgroundThreads.factory("follow-detail"));
    private static final AtomicLong generation = new AtomicLong();
    private static final Runnable START = FollowChecker::start;

    private static volatile FollowList list;
    private static volatile SeasonList seasons;
    private static volatile Consumer<String> notice;
    private static volatile Future<?> roundTask;

    private FollowChecker() {
    }

    private static synchronized FollowList list() {
        if (list == null) list = new FollowList(Prefers.getString(SAVED));
        return list;
    }

    private static synchronized SeasonList seasons() {
        if (seasons == null) seasons = new SeasonList(Prefers.getString(SAVED_SEASONS));
        return seasons;
    }

    private static synchronized void save() {
        Prefers.put(SAVED, list().save());
        Prefers.put(SAVED_SEASONS, seasons().save());
    }

    /** The reminder was switched in Settings: without it the cards say nothing, whatever was found before. */
    public static void enable(boolean on) {
        Setting.putFollow(on);
        RefreshEvent.history();
        RefreshEvent.keep();
    }

    public static boolean updated(String key) {
        return Setting.isFollow() && list().updated(key);
    }

    /**
     * What the card of a title says before its source: 有更新, 新出第2季 (since the title was last open), 已有第2季 (there
     * before) or both. watched: of the history, since only the last season watched says that there is another.
     */
    public static String mark(String key, Collection<SeasonList.Title> watched, String source) {
        int season = Setting.isFollow() ? seasons().later(title(key), watched) : 0;
        return PosterLabel.follow(updated(key), season, season > 0 && seasons().fresh(title(key)), source);
    }

    /** Whether that is news: 有更新 or 新出第2季. A season that was there before is none. */
    public static boolean news(String key, Collection<SeasonList.Title> watched) {
        return updated(key) || Setting.isFollow() && seasons().fresh(title(key)) && seasons().later(title(key), watched) > 0;
    }

    /** The titles of the history, for mark(). */
    public static Set<SeasonList.Title> watched(List<History> history) {
        Set<SeasonList.Title> watched = new HashSet<>();
        for (History item : history) watched.add(title(item.getKey()));
        return watched;
    }

    /** Whether the source is known to have other seasons of the title, so that its page can offer them. */
    public static boolean linksSeasons(String key) {
        return seasons().links(title(key));
    }

    /** What the source answered on the title's own page, where the user sees it. */
    public static void seasonsListed(String key, String name, SeasonTitles.Group group) {
        listed(title(key), name, group, true);
        Task.execute(FollowChecker::save);
    }

    /** group: null when the source has the title and no other season of it. */
    private static boolean listed(SeasonList.Title title, String name, SeasonTitles.Group group, boolean shown) {
        Map<Integer, String> numbers = new LinkedHashMap<>();
        if (group == null) numbers.put(SeasonTitles.numberAlone(name), title.id());
        else for (SeasonTitles.Season season : group.seasons()) numbers.put(season.number(), season.entry().id());
        return seasons().listed(title, numbers, shown, System.currentTimeMillis());
    }

    /** key: as the history has it, the source, the title and the configuration. */
    private static SeasonList.Title title(String key) {
        String[] parts = key.split(AppDatabase.SYMBOL);
        return new SeasonList.Title(parts[parts.length - 1] + AppDatabase.SYMBOL + parts[0], parts.length > 1 ? parts[1] : "");
    }

    /** The user opened the title: what is there now counts as known. */
    public static void seen(String key, List<Flag> flags) {
        boolean updated = list().seen(key, episodes(flags));
        updated |= seasons().seen(title(key));
        Task.execute(FollowChecker::save);
        if (!updated) return;
        RefreshEvent.history();
        RefreshEvent.keep();
    }

    /** Home is on screen. notice gets the text announcing new episodes. */
    public static void resume(Consumer<String> notice) {
        pause();
        FollowChecker.notice = notice;
        if (Setting.isFollow()) App.post(START, START_DELAY_MS);
    }

    public static void pause() {
        synchronized (FollowChecker.class) {
            generation.incrementAndGet();
        }
        notice = null;
        App.removeCallbacks(START);
        Future<?> future = roundTask;
        if (future != null) future.cancel(true);
    }

    private static void start() {
        if (notice == null || !Setting.isFollow()) return;
        if (!VodConfig.get().isReady() || (roundTask != null && !roundTask.isDone())) {
            App.post(START, START_DELAY_MS);
            return;
        }
        long token = generation.get(), revision = VodConfig.getDiscoveryRevision();
        roundTask = ROUND.submit(() -> round(token, revision));
    }

    private static boolean current(long token, long revision) {
        return token == generation.get() && revision == VodConfig.getDiscoveryRevision()
                && notice != null && Setting.isFollow() && !Thread.currentThread().isInterrupted();
    }

    /** Writes down what a source answered only while its round goes on: the title may be open by now, and say more. */
    private static synchronized boolean keep(long token, long revision, Runnable change) {
        if (!current(token, revision)) return false;
        change.run();
        return true;
    }

    private static void round(long token, long revision) {
        Map<String, Title> titles = titles();
        List<String> due = list().due(new ArrayList<>(titles.keySet()), System.currentTimeMillis(), ROUND_TITLES);
        int asked = 0, answered = 0, updated = 0;
        boolean blocked = false;
        for (String key : due) {
            if (!current(token, revision)) break;
            asked++;
            int count;
            try {
                count = DETAIL.call(() -> FollowCheckScope.call(() -> episodes(titles.get(key))), DETAIL_TIMEOUT_MS, value -> {});
                if (count > 0) answered++;
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                break;
            } catch (RejectedExecutionException busy) {
                // The call before it is still out: this title was not asked at all, and stays due.
                DiagnosticLog.write(App.get(), "follow_blocked", "active=" + DETAIL.active());
                blocked = true;
                break;
            } catch (TimeoutException slow) {
                DiagnosticLog.write(App.get(), "follow_blocked", "active=" + DETAIL.active());
                // A native call may ignore interruption. Do not queue more behind it.
                if (current(token, revision)) list().checked(key, 0, System.currentTimeMillis());
                blocked = true;
                break;
            } catch (Exception failure) {
                count = 0;
            }
            boolean[] more = new boolean[1];
            int episodes = count;
            if (!keep(token, revision, () -> more[0] = list().checked(key, episodes, System.currentTimeMillis()))) break;
            if (more[0]) updated++;
        }
        boolean answers = !blocked && seasons(titles, token, revision);
        save();
        DiagnosticLog.write(App.get(), "follow_round", "titles=" + titles.size() + " due=" + due.size() + " asked=" + asked + " answered=" + answered + " updated=" + updated);
        if (!current(token, revision)) return;
        // A title deleted meanwhile is not followed any more.
        List<String> followed = new ArrayList<>(titles().keySet());
        followed.retainAll(titles.keySet());
        Set<SeasonList.Title> watched = watched(History.get());
        // Even when nothing is due, an earlier undelivered notice must be offered again.
        App.post(() -> {
            if (!current(token, revision)) return;
            Map<String, Integer> pending = list().pending(followed);
            Map<String, Integer> out = new LinkedHashMap<>();
            for (String key : followed) {
                int season = seasons().untold(title(key), watched);
                if (season > 0) out.put(key, season);
            }
            if (answers || !pending.isEmpty() || !out.isEmpty()) {
                RefreshEvent.history();
                RefreshEvent.keep();
            }
            if (pending.isEmpty() && out.isEmpty()) return;
            Consumer<String> target = notice;
            if (target == null) return;
            Map<String, String> names = new LinkedHashMap<>();
            titles.forEach((key, title) -> names.put(key, out.containsKey(key) ? SeasonTitles.series(title.name(), seasons().number(title(key))) : title.name()));
            target.accept(FollowNotice.text(names, pending.keySet(), out));
            list().announced(pending);
            out.forEach((key, season) -> seasons().told(title(key), season));
            Task.execute(FollowChecker::save);
        });
    }

    /**
     * Asks for the seasons of the titles that are due, one search in the title's own source each. True when a card may have
     * something else to say now.
     */
    private static boolean seasons(Map<String, Title> titles, long token, long revision) {
        Map<SeasonList.Title, Title> series = new LinkedHashMap<>();
        Map<SeasonList.Title, String> keys = new LinkedHashMap<>();
        titles.forEach((key, title) -> {
            if (!canHaveSeasons(key, title)) return;
            series.put(title(key), title);
            keys.put(title(key), key);
        });
        List<SeasonList.Title> due = seasons().due(series.keySet(), System.currentTimeMillis(), SearchCapacity.isLow() ? ROUND_SEASONS_LOW : ROUND_SEASONS);
        long started = SystemClock.elapsedRealtime();
        int asked = 0, answered = 0, linked = 0, out = 0;
        for (SeasonList.Title key : due) {
            if (!current(token, revision) || SystemClock.elapsedRealtime() - started > SEASONS_BUDGET_MS) break;
            asked++;
            Title title = series.get(key);
            String entry = keys.get(key);
            Site site = VodConfig.get().getSite(title.siteKey());
            try (SiteApi.SearchTask search = SiteApi.searchTask(site, SeasonTitles.keyword(title.name()), false, "1")) {
                Result result = DETAIL.call(() -> FollowCheckScope.call(search::call), SEASONS_TIMEOUT_MS, value -> {});
                SeasonListing listing = SeasonListing.of(result.getList());
                SeasonTitles.Group group = listing.group(!isShortDrama(site), list().count(entry) >= SERIES_EPISODES, title.vodId(), title.name(), "");
                boolean tells = listing.tells(title.vodId(), group);
                boolean[] more = new boolean[1];
                if (!keep(token, revision, () -> {
                    if (tells) more[0] = listed(key, title.name(), group, false);
                    else seasons().unanswered(key, System.currentTimeMillis(), SeasonList.CHECK_EVERY_MS);
                })) break;
                answered++;
                if (group != null) linked++;
                if (more[0]) out++;
                if (tells) App.post(() -> {
                    if (current(token, revision)) VodSeasons.remember(VodConfig.getUrl(), revision, title.siteKey(), title.name(), listing, SystemClock.elapsedRealtime());
                });
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                break;
            } catch (RejectedExecutionException busy) {
                DiagnosticLog.write(App.get(), "follow_blocked", "active=" + DETAIL.active());
                break;
            } catch (TimeoutException slow) {
                DiagnosticLog.write(App.get(), "follow_blocked", "active=" + DETAIL.active());
                if (current(token, revision)) seasons().unanswered(key, System.currentTimeMillis(), SeasonList.RETRY_MS);
                break;
            } catch (Exception failure) {
                if (current(token, revision)) seasons().unanswered(key, System.currentTimeMillis(), SeasonList.RETRY_MS);
                // A search of 短剧漫剧 has its own end (UnbrokenSearch) and goes on: the next title would only wait behind it.
                if (failure.getCause() instanceof TimeoutException) break;
            }
        }
        if (asked > 0) DiagnosticLog.write(App.get(), "follow_seasons", "titles=" + series.size() + " asked=" + asked + " answered=" + answered + " linked=" + linked + " new=" + out + " ms=" + (SystemClock.elapsedRealtime() - started));
        // A season gone from the list changes a card as well.
        return answered > 0;
    }

    /** A film has none, and in a source with films a title counts as one until it is known to have more than one episode. */
    private static boolean canHaveSeasons(String key, Title title) {
        Site site = VodConfig.get().getSite(title.siteKey());
        if (!site.isSearchable() || SeasonTitles.keyword(title.name()).isEmpty()) return false;
        return isShortDrama(site) || list().count(key) > 1 && !LastSources.isLast(site);
    }

    private static boolean isShortDrama(Site site) {
        return site.getType() == 3 && AiDramaRunner.supportedApi(site.getApi());
    }

    private record Title(String siteKey, String vodId, String name) {
    }

    /** Favorites first, then series watched lately, in the configuration in use. */
    private static Map<String, Title> titles() {
        Map<String, Title> titles = new LinkedHashMap<>();
        int cid = VodConfig.getCid();
        for (Keep item : Keep.getVod()) if (item.getCid() == cid) add(titles, item.getKey(), item.getSiteKey(), item.getVodId(), item.getVodName());
        long oldest = System.currentTimeMillis() - RECENT_MS;
        for (History item : History.get()) {
            if (item.getCreateTime() < oldest || item.getVodName() == null || item.getVodName().equals(item.getVodRemarks())) continue;
            add(titles, item.getKey(), item.getSiteKey(), item.getVodId(), item.getVodName());
        }
        return titles;
    }

    private static void add(Map<String, Title> titles, String key, String siteKey, String vodId, String name) {
        if (VodConfig.get().getSite(siteKey).isEmpty() || vodId.startsWith("msearch:") || vodId.startsWith("push://")) return;
        titles.putIfAbsent(key, new Title(siteKey, vodId, name));
    }

    private static int episodes(Title title) throws Exception {
        Result result = SiteApi.detailContent(title.siteKey(), title.vodId());
        return result.getList().isEmpty() ? 0 : episodes(result.getVod().getFlags());
    }

    private static int episodes(List<Flag> flags) {
        return FollowEpisodes.count(flags);
    }
}
