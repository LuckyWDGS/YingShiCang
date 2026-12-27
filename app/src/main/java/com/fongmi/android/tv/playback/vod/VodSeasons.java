package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.search.SeasonTitles;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The seasons of the title that is open (user 2026-12-26: after the first season of a 短剧漫剧 the second had to be looked
 * for by hand). Its source lists every season as a title of its own. They are asked for once, by the name without the season
 * and only when the first play address has answered, so that the film is not held up; the page shows them in a row, and after
 * the last episode the next one follows. A season opens as any title does, with a history of its own.
 */
public final class VodSeasons {

    // What the source listed for a name, for as long as the app runs: going from season to season asks nothing again. After
    // a day it is asked anew, since a TV on standby keeps the app for weeks and a series goes on meanwhile.
    private static final int NAMES = 32;
    private static final Pattern YEAR = Pattern.compile("(?:19|20)[0-9]{2}");
    static final long KEPT_MS = 24 * 60 * 60_000L;
    private static final Map<String, Listed> LISTED = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Listed> eldest) {
            return size() > NAMES;
        }
    };

    private record Listed(List<SeasonTitles.Entry> entries, long at) {
    }

    private final VodPlaybackController controller;
    private final VodPlaybackHost host;
    private final VodDataSource dataSource;
    private final VodPlaybackState state;
    private final LongSupplier clock;

    // The title that is open, by the more telling of the names its source has for it.
    private String name = "";
    private String pic = "";
    // Null while they are not known, or when there is no other.
    private SeasonTitles.Group group;
    private boolean known;
    private boolean asking;
    // Once for each opening; after that only when the season is over (goOn).
    private boolean asked;
    private long askedAt;
    private String keyword = "";
    // The episode at whose end the source was asked: not twice for one.
    private VodPlayRequest endAsked;
    // The episode after which the next season is to follow as soon as it is known, and whether it had ended or 下集 was pressed.
    private VodPlayRequest waiting;
    private boolean waitingEnd;
    private boolean waitingSays;
    // Opened from another season, and its detail has not come yet.
    private boolean linked;
    // The season picked, or the one that was to follow, could not be opened. The page still shows it.
    private boolean failed;
    // Another source's title in place of the one opened: what the page was called is not a name of this one.
    private boolean switched;

    VodSeasons(VodPlaybackController controller, VodPlaybackHost host, VodDataSource dataSource, VodPlaybackState state, LongSupplier clock) {
        this.controller = controller;
        this.host = host;
        this.dataSource = dataSource;
        this.state = state;
        this.clock = clock;
    }

    /** What the source of a title told the reminder (FollowChecker), so that its page has the row at once; at: on the clock since the start of the device. On the main thread. */
    public static void remember(String config, long revision, String site, String name, List<SeasonTitles.Entry> entries, long at) {
        LISTED.put(listKey(config, revision, site, name), new Listed(entries, at));
    }

    /**
     * What the source listed for the title of this id and name. films: it has films as well, so that only what is said to be
     * a series counts (SeasonTitles.isSerial), and nothing older than the season before it: 流星花园2 (2002) follows no 流星花园
     * of 2018.
     */
    public static List<SeasonTitles.Entry> entries(List<Vod> items, boolean films, String id, String name) {
        if (!films) return items.stream().map(VodSeasons::entry).toList();
        int number = SeasonTitles.number(name), year = items.stream().filter(item -> item.getId().equals(id)).mapToInt(VodSeasons::year).findFirst().orElse(0);
        return items.stream().filter(item -> item.getId().equals(id) || SeasonTitles.isSerial(item.getName(), item.getRemarks()) && isInOrder(SeasonTitles.number(item.getName()), year(item), number, year))
                .map(VodSeasons::entry).toList();
    }

    private static boolean isInOrder(int number, int year, int ownNumber, int ownYear) {
        return year == 0 || ownYear == 0 || Integer.signum(year - ownYear) * Integer.signum(number - ownNumber) >= 0;
    }

    private static int year(Vod item) {
        Matcher year = YEAR.matcher(item.getYear());
        return year.find() ? Integer.parseInt(year.group()) : 0;
    }

    /** For the tests: another run of the app. */
    static void forgetAll() {
        LISTED.clear();
    }

    /** Another title, or this one's detail anew: what was asked for it is called off with its detail (VideoViewModel). */
    void interrupted() {
        asking = false;
        stopWaiting();
    }

    void reset() {
        interrupted();
        group = null;
        known = asked = linked = failed = switched = false;
        endAsked = null;
    }

    void sourceSwitched() {
        reset();
        switched = true;
    }

    boolean offered() {
        return host.linksSeasons() && !controller.isConfigReplaced();
    }

    /** The source can call one title 极品皇太子 here and 极品皇太子第2季 there: the page and the history keep the name that tells the season. */
    void nameOf(Vod item) {
        if (!switched && offered()) item.setName(SeasonTitles.telling(item.getName(), host.getVodName()));
    }

    boolean isLinked() {
        return linked;
    }

    /** Whether the title now opening was picked as a season, or followed one; true once. */
    boolean takeLinked() {
        boolean value = linked;
        linked = false;
        return value;
    }

    /** The detail of the season that was opened from another has nothing to play. What the page says of it. */
    String unopened() {
        failed = true;
        return "第" + group.open().number() + "季暂时打不开\n可再点这一季重试，或改选其他季";
    }

    /** The season that could not be opened is asked for again; false when there is none. */
    boolean retry() {
        if (!failed) return false;
        pick(group.at());
        return true;
    }

    /** The title's detail is on the page. */
    void opened(Vod item) {
        interrupted();
        asked = failed = false;
        group = null;
        name = item.getName();
        pic = item.getPic();
        known = offered() && recall();
        render();
        // The page was made anew over a film that plays: no address will answer.
        if (state.getPlayingRequest() != null) addressAnswered();
    }

    /** The film has its address, or will not get it: what else is asked now holds nothing up. */
    void addressAnswered() {
        if (!asked && !known && offered()) ask();
    }

    private boolean ask() {
        keyword = SeasonTitles.keyword(name);
        asked = true;
        if (keyword.isEmpty()) return false;
        asking = true;
        askedAt = clock.getAsLong();
        dataSource.seasonContent(host.getVodKey(), keyword);
        return true;
    }

    void listed(VodSeasonResult result) {
        if (!asking || result == null || !result.key().equals(host.getVodKey()) || !result.keyword().equals(keyword)) return;
        asking = false;
        // Another configuration took its place meanwhile: its sources do not know these titles.
        if (!offered()) {
            stopWaiting();
            return;
        }
        boolean failed = result.items() == null;
        if (!failed) {
            List<SeasonTitles.Entry> entries = entries(result.items(), host.listsFilms(), host.getVodId(), name);
            LISTED.put(listKey(), new Listed(entries, clock.getAsLong()));
            known = recall();
            render();
            host.seasonsListed(entries, group);
        }
        DiagnosticLog.write(App.get(), "season_link", "seasons=" + (group == null ? 0 : group.seasons().size()) + " at=" + (group == null ? 0 : group.open().number())
                + " ms=" + (clock.getAsLong() - askedAt) + " outcome=" + (failed ? "failed" : group == null ? "none" : "ok"));
        followWaited();
    }

    private static SeasonTitles.Entry entry(Vod item) {
        return new SeasonTitles.Entry(item.getId(), item.getName(), item.getPic(), SeasonTitles.isCounted(item.getRemarks()));
    }

    private String listKey() {
        return listKey(dataSource.configUrl(), state.getResourceRevision(), host.getVodKey(), name);
    }

    private static String listKey(String config, long revision, String site, String name) {
        return config + "\n" + revision + "\n" + site + "\n" + SeasonTitles.base(name);
    }

    /** Takes the seasons from what the source listed before; false when it has not been asked, or too long ago. */
    private boolean recall() {
        Listed listed = LISTED.get(listKey());
        if (listed == null || clock.getAsLong() - listed.at() > KEPT_MS) return false;
        String id = host.getVodId();
        List<SeasonTitles.Entry> entries = SeasonTitles.with(listed.entries(), id, name, pic);
        // With what this page knows of its own title, for the pages of the other seasons.
        LISTED.put(listKey(), new Listed(entries, listed.at()));
        group = SeasonTitles.group(id, entries);
        if (group != null) rename(group.open().entry().name());
        return true;
    }

    /** Two seasons under one name would share their row in the history. */
    private void rename(String told) {
        if (told.equals(name)) return;
        name = told;
        if (state.getHistory() != null) state.getHistory().setVodName(told);
        host.renderFallbackName(told);
    }

    private void render() {
        host.renderSeasons(group == null ? List.of() : group.seasons().stream().map(SeasonTitles.Season::number).toList(), group == null ? -1 : group.at());
    }

    /** OK on a season of the row; on the open one it asks again for one that could not be opened. */
    void pick(int index) {
        if (group == null || index < 0 || index >= group.seasons().size() || index == group.at() && !failed) return;
        if (offered()) open(index, "pick");
        else host.showDetailMessage(VodPlaybackController.CONFIG_REPLACED);
    }

    /**
     * The season's last episode is over (ended), or 下集 was pressed on it. True when the next season follows, or may: it is
     * looked up now if it was not yet, and what is to be said without one is said then (says).
     */
    boolean goOn(boolean ended, boolean says) {
        // In a source with films a season is told less surely: it is for the user to pick (astra's review, 2026-12-27).
        if (!offered() || host.listsFilms()) return false;
        if (known) return follow(ended);
        VodPlayRequest request = state.getActiveRequest();
        if (request == null) return false;
        if (!asking) {
            // Over twice, at its credits and at its end, it is one episode.
            if (ended && request == endAsked || !ask()) return false;
            if (ended) endAsked = request;
        }
        boolean again = waiting == request;
        waitingEnd = ended && (!again || waitingEnd);
        waitingSays = says || again && waitingSays;
        waiting = request;
        // In the credits the film goes on meanwhile.
        if (waitingSays) host.awaitSeason(true);
        return true;
    }

    private boolean follow(boolean ended) {
        if (group == null || !group.hasNext()) return false;
        open(group.at() + 1, ended ? "end" : "button");
        return true;
    }

    /** The answer is there. Nothing follows any more once another episode plays, or the one that had ended plays again. */
    private void followWaited() {
        if (waiting == null) return;
        boolean ended = waitingEnd, says = waitingSays, still = waiting == state.getActiveRequest() && (!ended || isAtEnd());
        stopWaiting();
        if (still && !(known && follow(ended)) && says) controller.sayNoNext();
    }

    /** A player may have no place left once the film is over. */
    private boolean isAtEnd() {
        long position = host.getPlayerPosition();
        return position <= 0 || VodSkipPolicy.isOver(position, host.getPlayerDuration(), state.getHistory() == null ? 0 : state.getHistory().getLineEnding());
    }

    /** The user stays: the episode that ended, or 下集 was pressed on, plays again. */
    void stay() {
        stopWaiting();
    }

    private void stopWaiting() {
        if (waiting == null) return;
        waiting = null;
        if (waitingSays) host.awaitSeason(false);
        waitingEnd = waitingSays = false;
    }

    private void open(int index, String why) {
        SeasonTitles.Group target = new SeasonTitles.Group(group.seasons(), index);
        int from = group.open().number(), to = target.open().number();
        DiagnosticLog.write(App.get(), "season_next", "from=" + from + " to=" + to + " why=" + why);
        if (!"pick".equals(why)) host.showNextSeason(from, to);
        SeasonTitles.Entry entry = target.open().entry();
        host.openSeason(entry.id(), entry.name(), entry.pic());
        // The opening has emptied this (reset). The row stands meanwhile, with the season that was picked marked.
        group = target;
        known = linked = true;
        render();
    }

    /** Whether the title ends with this line: another one that has later episodes says that it does not. */
    static boolean isWhole(Flag line, List<Flag> lines) {
        int last = last(line);
        return lines.stream().allMatch(item -> last(item) <= last);
    }

    private static int last(Flag line) {
        return line.getEpisodes().stream().mapToInt(Episode::getNumber).max().orElse(-1);
    }

    /** Watched to the end of its last episode, the lines being in the source's order. */
    static boolean isWatched(History history, List<Flag> lines) {
        if (history == null || !VodSkipPolicy.isOver(history.getPosition(), history.getDuration(), history.getLineEnding())) return false;
        for (Flag line : lines) {
            if (!line.getFlag().equals(history.getVodFlag()) || line.getEpisodes().isEmpty()) continue;
            Episode last = line.getEpisodes().get(line.getEpisodes().size() - 1);
            return last.getName().equalsIgnoreCase(history.getVodRemarks()) && isWhole(line, lines);
        }
        return false;
    }
}
