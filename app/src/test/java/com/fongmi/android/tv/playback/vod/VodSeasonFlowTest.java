package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.search.SeasonListing;
import com.fongmi.android.tv.search.SeasonTitles;
import com.fongmi.android.tv.playback.PlaybackResult;

import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** From one season of a 短剧漫剧 to the next, through the controller with a stand-in page and source. */
public class VodSeasonFlowTest {

    private static final String AI = "ai";
    private static final long EPISODE_MS = 100_000;

    // The page: what it is open on, and what it was told to do.
    private String key = AI;
    private String id = "s1";
    private String name = "反向拿捏第1季";
    private boolean links = true;
    private boolean fromSearch;
    private int closed;
    private String shown = "";
    private String message = "";
    private int cards = -1;
    private long position;
    private final List<String> rows = new ArrayList<>();
    private final List<String> opened = new ArrayList<>();
    private final List<String> notices = new ArrayList<>();
    // The source has films as well, and what the reminder was told of its answers.
    private boolean films;
    private final List<String> told = new ArrayList<>();
    private int noNext;
    private boolean awaited;
    private int awaits;
    // The source: what it was asked for.
    private final List<String> lookups = new ArrayList<>();
    private final List<VodPlayRequest> requests = new ArrayList<>();
    private int freshDetails;
    private String config = "配置一";
    private long now = 1_000;

    private final Map<String, History> stored = new HashMap<>();
    private final VodPlaybackState state = new VodPlaybackState();
    private VodPlaybackController controller;

    private final VodPlaybackHost page = (VodPlaybackHost) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{VodPlaybackHost.class}, (proxy, method, args) -> {
        switch (method.getName()) {
            case "getVodKey": return key;
            case "getVodId": return id;
            case "getVodName": return name;
            case "getHistoryKey": return key + "@@@" + id + "@@@0";
            case "isSiteChangeable": return true;
            case "isFromCollect": return fromSearch;
            case "finishVod": closed++; return null;
            case "resetPlaybackForError": shown = (String) args[0]; return null;
            case "renderEpisodes": cards = ((List<?>) args[0]).size(); return null;
            case "linksSeasons": return links && key.equals(AI);
            case "listsFilms": return films;
            case "seasonsListed": told.add(args[0] == null ? "none" : "" + ((SeasonTitles.Group) args[0]).seasons().size()); return null;
            case "hasPlaybackSession": return true;
            case "getPlayerPosition": return position;
            case "getPlayerDuration": return EPISODE_MS;
            case "renderFallbackName": name = (String) args[0]; return null;
            case "renderDetail": name = ((Vod) args[0]).getName(); return null;
            case "renderSeasons": rows.add(args[0] + "@" + args[1]); return null;
            case "prepareSource": key = ((Vod) args[0]).getSiteKey(); id = ((Vod) args[0]).getId(); return null;
            case "showNextSeason": notices.add(args[0] + ">" + args[1]); return null;
            case "showNoNext": noNext++; return null;
            case "awaitSeason": awaited = (Boolean) args[0]; if (awaited) awaits++; return null;
            case "openSeason": openSeason((String) args[0], (String) args[1]); return null;
            case "showDetailMessage": message = (String) args[0]; return null;
        }
        Class<?> type = method.getReturnType();
        return type == boolean.class ? false : type == int.class ? (Object) 0 : type == long.class ? 0L : type == String.class ? "" : null;
    });

    private final VodDataSource source = new VodDataSource() {
        @Override public String configUrl() { return config; }
        @Override public void detailContent(String key, String id) {}
        @Override public void freshDetail(String key, String id) { freshDetails++; }
        @Override public void playerContent(VodPlayRequest request) { requests.add(request); }
        @Override public void preloadContent(VodPlayRequest request) {}
        @Override public void searchContent(List<Site> sites, String keyword, boolean quick) {}
        @Override public void seasonContent(String key, String keyword) { lookups.add(keyword); }
    };

    /** As the TV's page does it. */
    private void openSeason(String id, String name) {
        opened.add(id);
        this.id = id;
        this.name = name;
        controller.reset();
        controller.checkId();
    }

    private static final class Title extends Vod {
        private final String id;
        private final String remarks;
        private String name;

        Title(String id, String name, String remarks, Flag... lines) {
            this.id = id;
            this.name = name;
            this.remarks = remarks;
            getFlags().addAll(List.of(lines));
        }

        @Override public String getId() { return id; }
        @Override public String getName() { return name; }
        @Override public void setName(String name) { this.name = name; }
        @Override public String getRemarks() { return remarks; }
    }

    @Before
    public void setUp() {
        VodSeasons.forgetAll();
        makePage();
        controller.checkId();
    }

    private void makePage() {
        controller = new VodPlaybackController(page, source, state, new Rows(), () -> now) {
            @Override MediaMetadata metadata(Episode episode) { return MediaMetadata.EMPTY; }
        };
    }

    /** The histories, without the database. */
    private final class Rows extends VodHistoryPolicy {
        @Override public History findOrCreate(String key, int cid, String mark, Vod item) {
            History history = stored.computeIfAbsent(key, k -> {
                History fresh = new History();
                fresh.setKey(k);
                fresh.setVodFlag(item.getFlags().get(0).getFlag());
                fresh.setVodRemarks(item.getFlags().get(0).getEpisodes().get(0).getName());
                return fresh;
            });
            history.setVodName(item.getName());
            return history;
        }
        @Override public boolean isWatched(String key, int cid, Vod item) { return VodSeasons.isWatched(stored.get(key), item.getFlags()); }
        @Override public String wanted(String key, int cid, String mark, String name) { return stored.containsKey(key) ? stored.get(key).getVodRemarks() : ""; }
        @Override public boolean isDrama(int cid, String site) { return false; }
        @Override public List<String> dramasOf(String key, int cid, String name) { return List.of(); }
        @Override public History leftWith(String key, int cid, String name) { return null; }
        @Override public void save(History history) {}
        @Override public void save(History history, boolean exit) {}
        @Override public void saveCurrent(History history) {}
        @Override public void saveProgress(History history, boolean exit, long time, long position, long duration) {}
    }

    private static Flag line(String name, int episodes) {
        Flag flag = new Flag(name);
        for (int i = 1; i <= episodes; i++) flag.getEpisodes().add(Episode.create("第" + i + "集", name + "/" + i));
        return flag;
    }

    private void place(String id, int episode, long position) {
        History history = new History();
        history.setKey(AI + "@@@" + id + "@@@0");
        history.setVodFlag("一");
        history.setVodRemarks("第" + episode + "集");
        history.setPosition(position);
        history.setDuration(EPISODE_MS);
        stored.put(history.getKey(), history);
    }

    private void detail(Flag... lines) {
        controller.onDetailResult(new VodDetailResult(key, id, Result.vod(new Title(id, name, "", lines))));
    }

    private void address() {
        Result result = new Result();
        result.setUrl("http://127.0.0.1/" + requests.size());
        controller.onPlaybackResult(new PlaybackResult<>(last(), result));
        controller.playbackReady();
    }

    /** At once and without a word from the source. */
    private void addressFails() {
        controller.onPlaybackResult(new PlaybackResult<>(last(), null, new java.io.IOException("Player response unavailable")));
    }

    private VodPlayRequest last() {
        return requests.get(requests.size() - 1);
    }

    /** The title is open and plays the last of its three episodes. */
    private void playLast() {
        place(id, 3, 20_000);
        detail(line("一", 3));
        address();
        position = 50_000;
    }

    private void listed(Vod... items) {
        controller.onSeasonResult(new VodSeasonResult(key, lookups.get(lookups.size() - 1), List.of(items)));
    }

    private void lookupFails() {
        controller.onSeasonResult(new VodSeasonResult(key, lookups.get(lookups.size() - 1), null));
    }

    private void listedAll() {
        listed(new Title("up", "反向拿捏", ""), new Title("s3", "反向拿捏第3季", "共110集"), new Title("s1", "反向拿捏第1季", "共126集"), new Title("s2", "反向拿捏第2季", "共120集"));
    }

    private void ends() {
        position = EPISODE_MS;
        controller.playbackEnded();
    }

    private void configLoads(String address) {
        config = address;
        new VodConfig().config(null);
    }

    private String row() {
        return rows.get(rows.size() - 1);
    }

    @Test
    public void theSeasonsAreAskedForOnceAndNotBeforeTheAddressHasAnswered() {
        detail(line("一", 3));
        assertEquals("一/1", last().getId());
        assertTrue(lookups.isEmpty());
        address();
        assertEquals(List.of("反向拿捏"), lookups);
        assertEquals("[]@-1", row());
        listedAll();
        assertEquals("[1, 2, 3]@0", row());
        controller.nextEpisode(true);
        address();
        assertEquals("another episode asks nothing", 1, lookups.size());
    }

    @Test
    public void anAddressAskedForASecondTimeComesFirst() {
        detail(line("一", 3));
        addressFails();
        assertEquals("asked once more in place", 2, requests.size());
        assertTrue(lookups.isEmpty());
        addressFails();
        assertEquals("given up", 1, lookups.size());
        listedAll();
        assertEquals("[1, 2, 3]@0", row());
        controller.pickSeason(1);
        detail(line("一", 5));
        assertEquals("一/1", last().getId());
    }

    @Test
    public void goingFromSeasonToSeasonAsksNothingAgain() {
        detail(line("一", 3));
        address();
        listedAll();
        controller.pickSeason(1);
        assertEquals(List.of("s2"), opened);
        assertEquals("marked at once", "[1, 2, 3]@1", row());
        assertTrue("picked by hand there is nothing to say", notices.isEmpty());
        detail(line("一", 5));
        assertEquals("[1, 2, 3]@1", row());
        assertEquals("一/1", last().getId());
        address();
        controller.pickSeason(0);
        detail(line("一", 3));
        address();
        assertEquals(List.of("s2", "s1"), opened);
        assertEquals("[1, 2, 3]@0", row());
        assertEquals(1, lookups.size());
        controller.pickSeason(0);
        controller.pickSeason(7);
        controller.pickSeason(-1);
        assertEquals("the open one is open, and there are no others", 2, opened.size());
    }

    @Test
    public void aSourceWithFilmsLinksOnlyWhatIsASeries() {
        films = true;
        name = "战狼";
        id = "w1";
        detail(line("一", 3));
        address();
        listed(new Title("w1", "战狼", "HD"), new Title("w2", "战狼2", "HD国语"));
        assertEquals("[]@-1", row());
        assertEquals("none", told.get(0));
        controller.reset();
        name = "庆余年";
        id = "q1";
        detail(line("一", 3));
        address();
        listed(new Title("q1", "庆余年", "全46集"), new Title("q2", "庆余年 第二季", "4K"), new Title("m", "庆余年2", "电影解说"));
        assertEquals("[1, 2]@0", row());
        assertEquals("2", told.get(1));
        ends();
        controller.nextEpisode(true);
        assertTrue("there it is for the user to pick", opened.isEmpty());
        controller.pickSeason(1);
        assertEquals(List.of("q2"), opened);
    }

    @Test
    public void anAnswerWithoutTheTitleIsNotBelieved() {
        playLast();
        listed();
        assertEquals("[]@-1", row());
        assertTrue("nothing to remember", told.isEmpty());
        ends();
        assertEquals("so it is asked once more at the end", 2, lookups.size());
        listedAll();
        assertEquals(List.of("s2"), opened);
    }

    @Test
    public void theRowStaysGoodWhenTheReminderKnowsNothingOfTheTitle() {
        films = true;
        name = "庆余年";
        id = "q1";
        detail(line("一", 3));
        address();
        listed(new Title("q1", "庆余年", "全46集"), new Title("q2", "庆余年第二季", "4K"));
        // The source has given the title another id: the reminder does not know it, but the configuration is the same.
        links = false;
        controller.pickSeason(1);
        assertEquals("", message);
        assertEquals(List.of("q2"), opened);
    }

    @Test
    public void theWayBackLeadsToTheVersionItCameFrom() {
        films = true;
        name = "纸牌屋";
        id = "us1";
        detail(line("一", 3));
        address();
        listed(new Title("uk", "纸牌屋", "全4集"), new Title("us1", "纸牌屋", "全13集"), new Title("us2", "纸牌屋第二季", "全13集"));
        assertEquals("[1, 2]@0", row());
        controller.pickSeason(1);
        detail(line("一", 3));
        address();
        assertEquals("[1, 2]@1", row());
        controller.pickSeason(0);
        assertEquals(List.of("us2", "us1"), opened);
    }

    @Test
    public void whatTheReminderFoundIsInTheRowAtOnce() {
        VodSeasons.remember(config, state.getResourceRevision(), AI, "反向拿捏", SeasonListing.of(List.of(new Title("s1", "反向拿捏第1季", "共3集"), new Title("s2", "反向拿捏第2季", "共5集"))), now);
        detail(line("一", 3));
        assertEquals("[1, 2]@0", row());
        address();
        assertTrue("nothing is asked again", lookups.isEmpty());
    }

    @Test
    public void afterADayTheSourceIsAskedAnew() {
        detail(line("一", 3));
        address();
        listedAll();
        now += VodSeasons.KEPT_MS + 1;
        controller.pickSeason(1);
        detail(line("一", 5));
        assertEquals("[]@-1", row());
        address();
        assertEquals(2, lookups.size());
        listedAll();
        assertEquals("[1, 2, 3]@1", row());
    }

    @Test
    public void afterTheLastEpisodeTheNextSeasonFollows() {
        playLast();
        listedAll();
        ends();
        assertEquals(List.of("s2"), opened);
        assertEquals(List.of("1>2"), notices);
        assertEquals(0, noNext);
        detail(line("一", 5));
        assertEquals("一/1", last().getId());
        address();
        assertEquals(1, lookups.size());
    }

    @Test
    public void theCreditsAndTheButtonLeadOnToo() {
        playLast();
        listedAll();
        state.getHistory().setLineSkip(0, 10_000);
        controller.onTimeChanged(1, 95_000, EPISODE_MS);
        assertEquals(List.of("s2"), opened);
        place("s2", 5, 20_000);
        detail(line("一", 5));
        address();
        controller.nextEpisode(true);
        assertEquals(List.of("s2", "s3"), opened);
        assertEquals(List.of("1>2", "2>3"), notices);
        place("s3", 2, 20_000);
        detail(line("一", 2));
        address();
        ends();
        assertEquals("there is no fourth", 1, noNext);
        assertEquals(2, opened.size());
    }

    @Test
    public void inTheMiddleOfASeasonTheNextEpisodeFollows() {
        place("s1", 1, 20_000);
        detail(line("一", 3));
        address();
        listedAll();
        ends();
        assertEquals("一/2", last().getId());
        assertTrue(opened.isEmpty());
    }

    @Test
    public void aTitleWithoutOtherSeasonsEndsAsBefore() {
        playLast();
        listed(new Title("s1", "反向拿捏第1季", "共126集"), new Title("x", "穿越妯娌太飒了！《反向拿捏：和闺蜜穿七零》", "共80集"));
        assertEquals("[]@-1", row());
        ends();
        assertEquals(1, noNext);
        assertEquals(1, lookups.size());
        assertTrue(opened.isEmpty());
    }

    @Test
    public void whatCouldNotBeAskedAtTheStartIsAskedOnceAtTheEnd() {
        playLast();
        lookupFails();
        state.getHistory().setLineSkip(0, 10_000);
        controller.onTimeChanged(1, 95_000, EPISODE_MS);
        assertEquals("in the credits", 2, lookups.size());
        assertEquals("the film goes on meanwhile", 0, awaits);
        ends();
        assertEquals("the same episode", 2, lookups.size());
        assertTrue(awaited);
        assertEquals("nothing is said before the source has", 0, noNext);
        listedAll();
        assertFalse(awaited);
        assertEquals(List.of("s2"), opened);
        assertEquals(List.of("1>2"), notices);
    }

    @Test
    public void aSecondFailureEndsTheTitleAsBefore() {
        playLast();
        lookupFails();
        ends();
        assertEquals(2, lookups.size());
        lookupFails();
        assertEquals(1, noNext);
        assertFalse(awaited);
        ends();
        assertEquals("not twice for one episode", 2, lookups.size());
        assertEquals(2, noNext);
        // The user asks for it.
        controller.nextEpisode(true);
        assertEquals(3, lookups.size());
        listedAll();
        assertEquals(List.of("s2"), opened);
    }

    @Test
    public void theFirstQuestionStillUnderWayAtTheEndIsWaitedFor() {
        playLast();
        ends();
        ends();
        assertEquals(1, lookups.size());
        listedAll();
        assertEquals(List.of("s2"), opened);
    }

    @Test
    public void anotherEpisodeMeanwhileEndsTheWaiting() {
        playLast();
        ends();
        controller.selectEpisode(state.getFlag().getEpisodes().get(0));
        listedAll();
        assertTrue(opened.isEmpty());
        assertEquals("the row is there all the same", "[1, 2, 3]@0", row());
        assertEquals(0, noNext);
        assertFalse(awaited);
    }

    @Test
    public void theEpisodePlayedAgainMeanwhileEndsTheWaiting() {
        playLast();
        ends();
        position = 12_000;
        listedAll();
        assertTrue(opened.isEmpty());
    }

    /** 下集 on the last episode, then 重播 before the seasons were known: the one that plays was meant. */
    @Test
    public void playedAgainMeanwhileTheEpisodeStays() {
        playLast();
        controller.nextEpisode(true);
        controller.replay();
        listedAll();
        assertTrue(opened.isEmpty());
        assertFalse(awaited);
        assertEquals(0, noNext);
    }

    @Test
    public void theRetriesOfOneSeasonAreNotThoseOfTheNext() {
        playLast();
        listedAll();
        for (int i = 0; i < 2; i++) {
            controller.playbackError("", false);
            address();
        }
        place("s2", 3, 20_000);
        controller.pickSeason(1);
        detail(line("一", 3));
        address();
        int asked = requests.size();
        controller.playbackError("", false);
        assertEquals("retried in place", asked + 1, requests.size());
    }

    @Test
    public void aConfigurationLoadedAnewIsAskedAnew() {
        playLast();
        listedAll();
        configLoads(config);
        controller.reset();
        controller.checkId();
        detail(line("一", 3));
        address();
        assertEquals(2, lookups.size());
    }

    /** What a plugin says of the film can come while the next one is awaited. */
    @Test
    public void wordOfAFilmThatIsGoneIsLeftAlone() {
        playLast();
        listedAll();
        controller.pickSeason(1);
        controller.updateVod(new Title("s1", "反向拿捏第1季", ""));
        assertEquals("s2", id);
    }

    @Test
    public void aSeasonOpensWhereItWasLeft() {
        place("s2", 4, 30_000);
        detail(line("一", 3));
        address();
        listedAll();
        controller.pickSeason(1);
        detail(line("一", 5));
        assertEquals("一/4", last().getId());
        assertEquals(30_000, state.getHistory().getPosition());
    }

    @Test
    public void aSeasonThatWasWatchedToItsEndStartsAgain() {
        place("s2", 5, EPISODE_MS - 1_000);
        playLast();
        listedAll();
        ends();
        detail(line("一", 5));
        assertEquals("一/1", last().getId());
        assertEquals(C.TIME_UNSET, state.getHistory().getPosition());
        address();
        // Its detail asked for again at the end of its last episode, it stays there.
        controller.selectEpisode(state.getFlag().getEpisodes().get(4));
        address();
        state.getHistory().setPosition(EPISODE_MS - 1_000);
        state.getHistory().setDuration(EPISODE_MS);
        controller.refreshDetail();
        detail(line("一", 5));
        assertEquals("第5集", state.getHistory().getVodRemarks());
        assertEquals(EPISODE_MS - 1_000, state.getHistory().getPosition());
    }

    @Test
    public void theEndOfAnEpisodeInTheMiddleIsNoEnd() {
        place("s2", 4, EPISODE_MS);
        detail(line("一", 3));
        address();
        listedAll();
        controller.pickSeason(1);
        detail(line("一", 5));
        assertEquals("一/4", last().getId());
    }

    @Test
    public void theKeptCopyDoesNotSayThatASeasonIsOver() {
        // Watched to the end of what there was; ten episodes have come since the copy was kept.
        place("s2", 20, EPISODE_MS);
        detail(line("一", 3));
        address();
        listedAll();
        controller.pickSeason(1);
        int asked = requests.size();
        controller.onDetailResult(new VodDetailResult(key, id, Result.vod(new Title(id, name, "", line("一", 20))), true));
        assertEquals("the source is asked first", 1, freshDetails);
        assertEquals(asked, requests.size());
        detail(line("一", 30));
        assertEquals("一/20", last().getId());
    }

    @Test
    public void openedInAnyOtherWayATitleStaysAtItsEnd() {
        place("s1", 3, EPISODE_MS);
        detail(line("一", 3));
        assertEquals("一/3", last().getId());
        address();
        listedAll();
        ends();
        assertEquals("and leads on", List.of("s2"), opened);
    }

    @Test
    public void nothingOfTheSeasonBeforeIsCarriedToAnotherSource() {
        playLast();
        listedAll();
        ends();
        detail(line("一", 3));
        for (int i = 0; i < 4 && key.equals(AI); i++) addressFails();
        Title other = new Title("o", "反向拿捏第2季", "");
        other.setSite(Site.get("other", "OTHER"));
        Result found = new Result();
        found.setList(List.of(other));
        controller.onSearchResult(found);
        assertEquals("other", key);
        detail(line("一", 5));
        assertEquals("not its third episode", "一/1", last().getId());
        assertEquals("another source has no such row", "[]@-1", row());
        address();
        assertEquals(1, lookups.size());
    }

    @Test
    public void aSeasonThatDoesNotOpenLeavesThePageAndItsRow() {
        playLast();
        listedAll();
        ends();
        controller.onDetailResult(new VodDetailResult(key, id, Result.error("暂时无法连接此资源，请稍后再试")));
        assertEquals("the page stays", 0, closed);
        assertTrue(shown, shown.contains("第2季"));
        assertEquals("the cards of the season before are not of this one", 0, cards);
        assertEquals("[1, 2, 3]@1", row());
        // The season picked again, the preview or 刷新 pressed: it is asked for again.
        controller.pickSeason(1);
        assertEquals(List.of("s2", "s2"), opened);
        controller.onDetailResult(new VodDetailResult(key, id, Result.error("暂时无法连接此资源，请稍后再试")));
        assertTrue(controller.retryShownFailure());
        assertFalse("under way", controller.retryShownFailure());
        controller.onDetailResult(new VodDetailResult(key, id, Result.error("暂时无法连接此资源，请稍后再试")));
        controller.refresh();
        assertEquals(4, opened.size());
        controller.onDetailResult(new VodDetailResult(key, id, Result.error("暂时无法连接此资源，请稍后再试")));
        // Or the one before.
        controller.pickSeason(0);
        assertEquals("s1", id);
        detail(line("一", 3));
        address();
        assertEquals("一/3", last().getId());
        assertFalse(controller.retryShownFailure());
        assertEquals(0, closed);
        assertEquals("said once", List.of("1>2"), notices);
    }

    @Test
    public void aSeasonWithNothingInItLeavesThePageAndItsRowToo() {
        for (boolean search : new boolean[]{true, false}) {
            fromSearch = search;
            setUp();
            playLast();
            listedAll();
            controller.pickSeason(2);
            shown = "";
            controller.onDetailResult(new VodDetailResult(key, id, Result.empty()));
            assertEquals(0, closed);
            assertTrue(shown, shown.contains("第3季"));
            assertEquals("[1, 2, 3]@2", row());
            id = "s1";
            name = "反向拿捏第1季";
        }
    }

    @Test
    public void anyOtherTitleThatDoesNotOpenClosesThePageAsBefore() {
        controller.onDetailResult(new VodDetailResult(key, id, Result.error("暂时无法连接此资源，请稍后再试")));
        assertEquals(1, closed);
    }

    @Test
    public void theCreditsLeadOnAgainInASeasonOpenedASecondTime() {
        playLast();
        listedAll();
        state.getHistory().setLineSkip(0, 10_000);
        controller.onTimeChanged(1, 95_000, EPISODE_MS);
        detail(line("一", 5));
        address();
        controller.pickSeason(0);
        detail(line("一", 3));
        address();
        assertEquals("watched to its end, it starts again", "一/1", last().getId());
        controller.selectEpisode(state.getFlag().getEpisodes().get(2));
        address();
        controller.onTimeChanged(2, 95_000, EPISODE_MS);
        assertEquals(List.of("s2", "s1", "s2"), opened);
    }

    @Test
    public void reversedTheListEndsWithTheFirstEpisode() {
        place("s1", 1, 20_000);
        stored.values().forEach(history -> history.setRevSort(true));
        detail(line("一", 3));
        address();
        listedAll();
        ends();
        assertTrue(opened.isEmpty());
        assertEquals(1, noNext);
    }

    @Test
    public void aLineWithHalfOfTheEpisodesEndsAsBefore() {
        place("s1", 3, 20_000);
        detail(line("一", 3), line("二", 6));
        address();
        listedAll();
        ends();
        assertTrue(opened.isEmpty());
        assertEquals(1, noNext);
        // The other line has them all.
        controller.pickFlag(state.getFlags().get(1));
        controller.selectEpisode(state.getFlag().getEpisodes().get(5));
        address();
        ends();
        assertEquals(List.of("s2"), opened);
    }

    @Test
    public void underAnotherConfigurationNoSeasonIsOpened() {
        playLast();
        ends();
        configLoads("配置二");
        listedAll();
        assertTrue("its sources do not know them", opened.isEmpty());
        assertFalse(awaited);
        controller.nextEpisode(true);
        assertEquals(1, noNext);
        assertEquals(1, lookups.size());
    }

    @Test
    public void aSeasonOfTheRowIsNotOpenedUnderAnotherConfiguration() {
        playLast();
        listedAll();
        configLoads("配置二");
        controller.pickSeason(1);
        assertTrue(opened.isEmpty());
        assertEquals(VodPlaybackController.CONFIG_REPLACED, message);
        // The same one loaded anew has the same titles.
        configLoads("配置一");
        controller.pickSeason(1);
        assertEquals(List.of("s2"), opened);
    }

    @Test
    public void anotherTitleOpenedMeanwhileHearsNothingOfTheAnswer() {
        playLast();
        ends();
        assertTrue(awaited);
        id = "z";
        name = "别的剧";
        controller.reset();
        controller.checkId();
        assertFalse(awaited);
        listedAll();
        assertTrue(opened.isEmpty());
        detail(line("一", 3));
        address();
        assertEquals(List.of("反向拿捏", "别的剧"), lookups);
        listed(new Title("z", "别的剧", "共80集"));
        assertEquals("[]@-1", row());
        assertEquals("别的剧", state.getHistory().getVodName());
    }

    @Test
    public void allSeasonsWatchedBeforeLeadToTheLastAndNoFurther() {
        place("s2", 5, EPISODE_MS);
        place("s3", 2, EPISODE_MS);
        place("s1", 3, EPISODE_MS);
        detail(line("一", 3));
        address();
        listedAll();
        for (int episodes : new int[]{5, 2}) {
            ends();
            detail(line("一", episodes));
            assertEquals("from its beginning", "一/1", last().getId());
            address();
            controller.selectEpisode(state.getFlag().getEpisodes().get(episodes - 1));
            address();
        }
        ends();
        ends();
        assertEquals(List.of("s2", "s3"), opened);
        assertEquals(2, noNext);
    }

    @Test
    public void reversedAndPlayedBackwardsTheLastEpisodeIsTheEnd() {
        place("s1", 3, 20_000);
        stored.values().forEach(history -> { history.setRevSort(true); history.setRevPlay(true); });
        detail(line("一", 3));
        address();
        listedAll();
        ends();
        assertEquals(List.of("s2"), opened);
    }

    @Test
    public void aPageThatDoesNotLinkAsksNothing() {
        links = false;
        playLast();
        ends();
        assertTrue(lookups.isEmpty());
        assertEquals(1, noNext);
    }

    @Test
    public void theNameThatTellsTheSeasonStays() {
        // The source's list called it 极品皇太子第2季, its detail does not.
        id = "b";
        name = "极品皇太子第2季";
        controller.reset();
        controller.checkId();
        controller.onDetailResult(new VodDetailResult(key, id, Result.vod(new Title(id, "极品皇太子", "", line("一", 3)))));
        assertEquals("极品皇太子第2季", state.getHistory().getVodName());
        address();
        assertEquals(List.of("极品皇太子"), lookups);
        listed(new Title("a", "极品皇太子", "共81集"), new Title("b", "极品皇太子", "共93集"));
        assertEquals("[1, 2]@1", row());
        controller.pickSeason(0);
        detail(line("一", 3));
        assertEquals("极品皇太子", state.getHistory().getVodName());
        assertEquals("the first one knows of the second", "[1, 2]@0", row());
        assertEquals(1, lookups.size());
    }

    @Test
    public void theNameTheListTellsIsTakenOver() {
        // Two rows of one name would be taken for one title by the history.
        id = "b";
        name = "极品皇太子";
        controller.reset();
        controller.checkId();
        detail(line("一", 3));
        address();
        listed(new Title("a", "极品皇太子", "共81集"), new Title("b", "极品皇太子第2季", "共93集"));
        assertEquals("[1, 2]@1", row());
        assertEquals("极品皇太子第2季", state.getHistory().getVodName());
        assertEquals("极品皇太子第2季", name);
    }

    @Test
    public void aPageMadeAnewOverAPlayingFilmHasItsRow() {
        detail(line("一", 3));
        address();
        listedAll();
        makePage();
        detail(line("一", 3));
        assertEquals("[1, 2, 3]@0", row());
        assertEquals(1, lookups.size());
        assertEquals(1, requests.size());
        // Before the answer had come: it is asked for by the new page.
        VodSeasons.forgetAll();
        makePage();
        detail(line("一", 3));
        assertEquals(2, lookups.size());
    }

    @Test
    public void anAnswerForAnotherTitleIsLeftAlone() {
        detail(line("一", 3));
        address();
        controller.onSeasonResult(new VodSeasonResult(key, "别的剧", List.of(new Title("z", "别的剧第2季", ""))));
        controller.onSeasonResult(new VodSeasonResult("other", "反向拿捏", List.of()));
        assertEquals("[]@-1", row());
        listedAll();
        assertEquals("[1, 2, 3]@0", row());
    }
}
