package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;
import androidx.room.InvalidationTracker;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Track;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.db.dao.ConfigDao;
import com.fongmi.android.tv.db.dao.DeviceDao;
import com.fongmi.android.tv.db.dao.HistoryDao;
import com.fongmi.android.tv.db.dao.KeepDao;
import com.fongmi.android.tv.db.dao.LiveDao;
import com.fongmi.android.tv.db.dao.SiteDao;
import com.fongmi.android.tv.db.dao.TrackDao;
import com.fongmi.android.tv.playback.PlaybackResult;
import com.fongmi.android.tv.utils.Task;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Two 短剧 of one name, ids 81 and 93 of the source ai, and other sources of that name, m and n: from the page down to the
 * table of the histories, which is the only stand-in.
 */
public class SameNameFlowTest {

    private static final String ONE = "81", TWO = "93";
    private static final String START = "1/" + C.TIME_UNSET;
    private static final long EPISODE_MS = 180_000;

    private final Map<String, History> table = Collections.synchronizedMap(new LinkedHashMap<>());
    private final List<VodPlayRequest> requests = new ArrayList<>();
    private final List<String> searches = new ArrayList<>();
    private final List<String> told = new ArrayList<>();
    private String key = "ai";
    private String id = ONE;
    private long now = 1_000_000_000_000L;
    private long position;
    private long duration = EPISODE_MS;
    private VodPlaybackState state;
    private VodPlaybackController controller;

    private final VodPlaybackHost page = (VodPlaybackHost) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{VodPlaybackHost.class}, (proxy, method, args) -> {
        told.add(method.getName());
        switch (method.getName()) {
            case "getVodKey": return key;
            case "getVodId": return id;
            case "getVodName": return "QA";
            case "getHistoryKey": return key + "@@@" + id + "@@@1";
            case "isSiteChangeable": case "hasPlaybackSession": return true;
            case "canTrackPlaybackProgress": return position > 0;
            case "getPlayerPosition": return position;
            case "getPlayerDuration": return duration;
            case "prepareSource": key = ((Vod) args[0]).getSiteKey(); id = ((Vod) args[0]).getId(); return null;
            case "setVodId": id = (String) args[0]; return null;
            case "stopPlaybackForRefresh": position = 0; return null;
        }
        Class<?> type = method.getReturnType();
        return type == boolean.class ? false : type == int.class ? (Object) 0 : type == long.class ? 0L : type == String.class ? "" : null;
    });

    private final VodDataSource source = new VodDataSource() {
        @Override public String configUrl() { return "c"; }
        @Override public int configId() { return 1; }
        @Override public void detailContent(String key, String id) {}
        @Override public void freshDetail(String key, String id) {}
        @Override public void playerContent(VodPlayRequest request) { requests.add(request); }
        @Override public void preloadContent(VodPlayRequest request) {}
        @Override public void searchContent(List<Site> sites, String keyword, boolean quick) { searches.add(keyword); }
    };

    @Before
    public void setUp() throws Exception {
        set(null, AppDatabase.class, "instance", new Database());
        Config config = new Config();
        config.setId(1);
        VodConfig.get().config(config);
        sites(new ArrayList<>(List.of(site("ai", "csp_AiDj"), site("m", "csp_M"), site("n", "csp_N"))));
    }

    @After
    public void tearDown() throws Exception {
        written();
        set(null, AppDatabase.class, "instance", null);
        VodConfig.get().config(null);
        sites(null);
    }

    private static void set(Object on, Class<?> type, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(on, value);
    }

    private static void sites(List<Site> sites) throws Exception {
        set(VodConfig.get(), VodConfig.class, "sites", sites);
    }

    private static Site site(String key, String api) {
        Site site = Site.get(key, key);
        site.setApi(api);
        return site;
    }

    /** The histories are written on a thread of their own. */
    private static void written() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        Task.executeSerial(done::countDown);
        assertTrue(done.await(5, TimeUnit.SECONDS));
    }

    private static Vod title(String site, String id, int episodes) {
        Vod title = new Vod() {
            @Override public String getName() { return "QA"; }
            @Override public String getId() { return id; }
        };
        title.setSite(Site.get(site, site));
        if (episodes == 0) return title;
        Flag line = new Flag("线路一");
        for (int i = 1; i <= episodes; i++) line.getEpisodes().add(Episode.create("第" + i + "集", "线路一/" + i));
        title.getFlags().add(line);
        return title;
    }

    private void page(String site, String title) {
        key = site;
        id = title;
        position = 0;
        state = new VodPlaybackState();
        controller = new VodPlaybackController(page, source, state, new VodHistoryPolicy(), () -> now) {
            @Override MediaMetadata metadata(Episode episode) { return MediaMetadata.EMPTY; }
        };
        controller.checkId();
    }

    private void opens() {
        controller.onDetailResult(new VodDetailResult(key, id, Result.vod(title(key, id, 60))));
    }

    private void hasNothing() {
        controller.onDetailResult(new VodDetailResult(key, id, Result.empty()));
    }

    private void open(String site, String title) {
        page(site, title);
        opens();
    }

    private void play() {
        Result result = new Result();
        result.setUrl("http://127.0.0.1/" + requests.size());
        controller.onPlaybackResult(new PlaybackResult<>(requests.get(requests.size() - 1), result));
        controller.playbackReady();
    }

    private void watch(int episode, long at) {
        controller.selectEpisode(state.getFlag().getEpisodes().get(episode - 1));
        play();
        position = at;
        controller.onTimeChanged(now += 10_000, at, duration);
    }

    private void leave() throws Exception {
        // As the page does: without a film there is no length to tell.
        boolean plays = position > 0;
        controller.saveHistory(true, now += 10_000, plays ? position : C.TIME_UNSET, plays ? duration : C.TIME_UNSET);
        controller.reset();
        position = 0;
        written();
    }

    /** Pressed among the other sources. */
    private void pick(String site, String title) {
        if (searches.isEmpty()) controller.search("QA");
        controller.selectSource(title(site, title, 0));
    }

    private void goesOnWith(String site, String title) {
        pick(site, title);
        opens();
        play();
    }

    private void fails() {
        for (int i = 0; i < 3; i++) {
            if (i > 0) play();
            controller.playbackError("x");
        }
    }

    private void found(Vod... items) {
        Result result = new Result();
        result.setList(List.of(items));
        controller.onSearchResult(result);
    }

    /** What the history page shows: ai81=40 is the first one, left at its episode 40. */
    private String cards() {
        return String.join(" ", new Rows().find(1, 0).stream().map(row -> row.getSiteKey() + row.getVodId() + "=" + number(row)).sorted().toList());
    }

    private String settledCards() throws Exception {
        written();
        return cards();
    }

    private String at() {
        return number(state.getHistory()) + "/" + state.getHistory().getPosition();
    }

    private static String number(History row) {
        return row.getVodRemarks().replaceAll("\\D", "");
    }

    @Test
    public void eachHasACardAndAPlace() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        controller.setOpening(5_000);
        leave();
        open("ai", TWO);
        assertEquals("not where the other was left", START, at());
        assertEquals("nor with its 片头", C.TIME_UNSET, state.getHistory().getLineOpening());
        watch(7, 30_000);
        leave();
        assertEquals("ai81=40 ai93=7", cards());
        open("ai", ONE);
        assertEquals("40/60000", at());
        assertEquals(5_000, state.getHistory().getLineOpening());
        leave();
        open("ai", TWO);
        assertEquals("7/30000", at());
    }

    /** The common case, as it was: one card, of the source watched last, and every source goes on from it. */
    @Test
    public void theOnlyOneOfItsNameGoesOnWithAnotherSourceAndBack() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        pick("m", "1");
        opens();
        assertEquals("40/60000", at());
        play();
        watch(45, 50_000);
        leave();
        assertEquals("m1=45", cards());
        open("ai", ONE);
        assertEquals("45/50000", at());
        watch(46, 1_000);
        leave();
        assertEquals("ai81=46", cards());
    }

    /** The first is watched on on another source, where its card is, before the second is opened at all. */
    @Test
    public void theSecondOpenedLaterBringsTheFirstOnesCardBack() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("m", "1");
        watch(45, 50_000);
        leave();
        assertEquals("m1=45", cards());
        open("ai", TWO);
        assertEquals(START, at());
        watch(3, 9_000);
        pick("m", "1");
        opens();
        assertEquals("its own place goes along", "3/9000", at());
        play();
        watch(4, 8_000);
        goesOnWith("ai", TWO);
        assertEquals("4/8000", at());
        watch(5, 7_000);
        leave();
        assertEquals("ai81=40 ai93=5", cards());
        open("ai", ONE);
        assertEquals("40/60000", at());
    }

    @Test
    public void openedAgainBeforeItsCardIsBackItIsItsOwnRecord() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        controller.setOpening(5_000);
        goesOnWith("m", "1");
        watch(45, 50_000);
        leave();
        // The second has nothing to play, and is only known by its name since.
        page("ai", TWO);
        hasNothing();
        found(title("m", "1", 0));
        opens();
        open("ai", ONE);
        assertEquals("40/60000", at());
        assertEquals(5_000, state.getHistory().getLineOpening());
    }

    @Test
    public void bothPlacesSurviveBeingWatchedOnOneOtherSource() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("m", "1");
        watch(41, 5_000);
        leave();
        open("ai", TWO);
        watch(3, 9_000);
        goesOnWith("m", "1");
        watch(4, 8_000);
        leave();
        assertEquals("ai81=40 ai93=3 m1=4", cards());
        open("m", "1");
        assertEquals("4/8000", at());
        // Which of the two it goes on from is not known: by itself neither is taken for it.
        play();
        fails();
        found(title("ai", ONE, 0), title("ai", TWO, 0), title("n", "1", 0));
        assertEquals("n", key);
    }

    @Test
    public void pickedAmongTheSourcesTheOtherOneOpensOnItsOwnRecord() throws Exception {
        open("ai", TWO);
        watch(7, 30_000);
        leave();
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("m", "1");
        watch(41, 5_000);
        pick("ai", TWO);
        opens();
        assertEquals("7/30000", at());
        leave();
        open("ai", ONE);
        assertEquals("40/60000", at());
    }

    /** 刚才的片源 leads back to the episode that was watched, though the other one was picked in between. */
    @Test
    public void whenTheOtherOneDoesNotOpenTheWayBackIsAsItWas() throws Exception {
        open("ai", TWO);
        watch(7, 30_000);
        leave();
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("m", "1");
        watch(41, 5_000);
        pick("ai", TWO);
        hasNothing();
        assertTrue(controller.isUnopened());
        pick("ai", ONE);
        opens();
        assertEquals("41/5000", at());
    }

    /** The search for other sources finds it under the same name, at the first step and at the second. */
    @Test
    public void theOtherOneIsNoOtherSourceByItself() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        fails();
        assertEquals(1, searches.size());
        found(title("ai", TWO, 0), title("m", "1", 0));
        assertEquals("m", key);
        opens();
        play();
        fails();
        found(title("ai", TWO, 0), title("n", "1", 0));
        assertEquals("n", key);
        opens();
        assertEquals("40/60000", at());
        written();
        assertEquals("none of them has played", "ai81=40", cards());
    }

    /** Its address or its detail fails, and the page goes on by itself: the film found is not of the one in the history. */
    @Test
    public void oneThatNeverPlayedIsKnownToo() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        leave();
        page("ai", TWO);
        hasNothing();
        found(title("ai", ONE, 0), title("m", "1", 0));
        assertEquals("m", key);
        opens();
        assertEquals(START, at());
        play();
        watch(2, 1_000);
        leave();
        assertEquals("ai81=40 m1=2", cards());
        open("ai", ONE);
        assertEquals("40/60000", at());
    }

    @Test
    public void openedFromTheSearchAnotherSourceTakesFromNeitherAndGivesToNeither() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        leave();
        open("ai", TWO);
        watch(7, 30_000);
        leave();
        open("m", "1");
        assertEquals(START, at());
        play();
        watch(2, 1_000);
        pick("ai", ONE);
        opens();
        assertEquals("40/60000", at());
        leave();
        assertEquals("ai81=40 ai93=7 m1=2", cards());
    }

    @Test
    public void aDeletedCardGoesWithWhatItStoodFor() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("m", "1");
        watch(45, 50_000);
        leave();
        table.get("m@@@1@@@1").forget();
        assertTrue(table.isEmpty());
        open("ai", ONE);
        assertEquals(START, at());
        watch(4, 1_000);
        leave();
        open("ai", TWO);
        watch(7, 1_000);
        goesOnWith("m", "1");
        watch(8, 1_000);
        leave();
        table.get("ai@@@93@@@1").forget();
        assertEquals("ai81=4 m1=8", cards());
        open("m", "1");
        play();
        watch(9, 1_000);
        leave();
        assertEquals("not taken for the first one's", "ai81=4 m1=9", cards());
        open("ai", TWO);
        assertEquals(START, at());
        table.get("ai@@@81@@@1").forget();
        table.get("m@@@1@@@1").forget();
        assertTrue("with the last card nothing of the name is known", table.isEmpty());
    }

    /** With both dramas known, another source's title still has one card when its source is changed. */
    @Test
    public void otherSourcesOfThatNameStillShareOneCard() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        leave();
        open("ai", TWO);
        watch(7, 1_000);
        leave();
        open("m", "1");
        play();
        watch(12, 1_000);
        goesOnWith("n", "1");
        watch(13, 1_000);
        leave();
        assertEquals("ai81=40 ai93=7 n1=13", cards());
    }

    private static History row(String site, String id, int episode, long time) {
        History row = new History();
        row.setKey(site + "@@@" + id + "@@@7");
        row.setCid(7);
        row.setVodName("QA");
        row.setVodRemarks("第" + episode + "集");
        row.setPosition(5);
        row.setDuration(EPISODE_MS);
        row.setCreateTime(time);
        return row;
    }

    /** They come the newest first, and are compared with what has that name already. */
    @Test
    public void bothArriveFromAPhone() {
        History.sync(1, List.of(row("m", "1", 45, 300), row("ai", ONE, 40, 200), row("ai", TWO, 7, 100)));
        assertEquals("ai81=40 ai93=7 m1=45", cards());
        table.clear();
        History.sync(1, List.of(row("ai", TWO, 7, 100), row("ai", ONE, 40, 200)));
        assertEquals("ai81=40 ai93=7", cards());
    }

    @Test
    public void theOnlyOneOfItsNameArrivesFromAPhoneAsBefore() {
        History.sync(1, List.of(row("ai", ONE, 40, 200)));
        History.sync(1, List.of(row("m", "1", 41, 300)));
        assertEquals("m1=41", cards());
        History.sync(1, List.of(row("ai", ONE, 40, 250)));
        assertEquals("an older one", "m1=41", cards());
        History.sync(1, List.of(row("ai", ONE, 42, 400)));
        assertEquals("ai81=42", cards());
        History.sync(1, List.of(row("ai", TWO, 7, 100)));
        assertEquals("ai81=42 ai93=7", cards());
    }

    /** The files of the next source are longer by a quarter of an hour: by their length they are no longer of one title. */
    @Test
    public void aLongerFileElsewhereIsStillTheSameTitle() throws Exception {
        open("n", "1");
        watch(7, 60_000);
        goesOnWith("m", "1");
        duration = 20 * 60_000;
        watch(9, 50_000);
        assertEquals("at once: the process can end", "m1=9", settledCards());
        leave();
        open("n", "1");
        assertEquals("9/50000", at());
        leave();
        duration = EPISODE_MS;
        open("ai", ONE);
        assertEquals("9/50000", at());
        watch(40, 60_000);
        goesOnWith("n", "1");
        duration = 20 * 60_000;
        watch(45, 50_000);
        leave();
        assertEquals("n1=45", cards());
    }

    /** m does not play either: the place still comes from n, and it is n's card that goes. */
    @Test
    public void itIsTheSourceWatchedThatGivesWay() throws Exception {
        open("n", "1");
        watch(7, 60_000);
        pick("m", "1");
        opens();
        pick("m", "2");
        hasNothing();
        goesOnWith("m", "3");
        duration = 20 * 60_000;
        watch(9, 50_000);
        leave();
        assertEquals("m3=9", cards());
    }

    @Test
    public void anOlderRecordOfTheSourceTriedIsLeftAsItIs() throws Exception {
        duration = 20 * 60_000;
        open("m", "1");
        play();
        watch(3, 9_000);
        leave();
        duration = EPISODE_MS;
        open("n", "1");
        watch(7, 60_000);
        leave();
        assertEquals("m1=3 n1=7", cards());
        open("n", "1");
        play();
        pick("m", "1");
        opens();
        assertEquals("7/60000", at());
        leave();
        assertEquals("it has not played", "m1=3 n1=7", cards());
    }

    /** Its address is refused and the detail asked anew, or the page is made anew: the place is in no row. */
    @Test
    public void whatCameAlongStaysUntilItPlays() throws Exception {
        open("ai", TWO);
        watch(7, 30_000);
        leave();
        open("ai", ONE);
        watch(40, 60_000);
        pick("m", "1");
        opens();
        opens();
        assertEquals("40/60000", at());
        controller.selectEpisode(state.getFlag().getEpisodes().get(41));
        opens();
        assertEquals("one pressed since", "42/" + C.TIME_UNSET, at());
    }

    @Test
    public void withNothingToOpenItsOwnPlaceGoesAlong() throws Exception {
        open("ai", TWO);
        watch(7, 30_000);
        goesOnWith("m", "1");
        watch(9, 20_000);
        leave();
        open("ai", ONE);
        watch(40, 60_000);
        leave();
        page("ai", ONE);
        hasNothing();
        found(title("ai", TWO, 0), title("m", "1", 0));
        assertEquals("m", key);
        opens();
        assertEquals("not where the other one was left there", "40/60000", at());
        play();
        watch(41, 1_000);
        leave();
        assertEquals("ai81=40 ai93=7 m1=41", cards());
        // The other source's card, whose source has it no more.
        page("m", "1");
        hasNothing();
        found(title("n", "1", 0));
        opens();
        assertEquals("41/1000", at());
        play();
        watch(42, 1_000);
        leave();
        assertEquals("ai81=40 ai93=7 n1=42", cards());
    }

    @Test
    public void withNothingToOpenAndNeverWatchedItStarts() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("m", "1");
        watch(45, 50_000);
        leave();
        page("ai", TWO);
        hasNothing();
        found(title("m", "1", 0));
        opens();
        assertEquals("m was watched for the first one", "1", number(state.getHistory()));
        play();
        watch(2, 1_000);
        leave();
        assertEquals("ai81=40 m1=2", cards());
        page("ai", TWO);
        hasNothing();
        found(title("m", "1", 0));
        opens();
        assertEquals("and since then for this one", "2/1000", at());
    }

    /** Opened from the kept copy of its detail and left before it plays. */
    @Test
    public void whatNeverPlayedIsNotWrittenOverTheRowPutAside() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("m", "1");
        watch(41, 5_000);
        leave();
        open("ai", ONE);
        controller.updateVod(title("ai", ONE, 60));
        leave();
        assertEquals("m1=41", cards());
        open("ai", TWO);
        watch(3, 9_000);
        leave();
        assertEquals("ai81=40 ai93=3 m1=41", cards());
    }

    /** Left without a word of the first one's card until the second had played. */
    @Test
    public void theFirstOnesCardIsBackAsSoonAsTheSecondIsKnown() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("m", "1");
        watch(41, 5_000);
        leave();
        page("ai", TWO);
        hasNothing();
        found(title("m", "1", 0));
        assertEquals("ai81=40 m1=41", settledCards());
    }

    @Test
    public void anotherTitleOfTheNameDeletedTakesNothingWithIt() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("m", "1");
        watch(41, 5_000);
        leave();
        table.put("n@@@9@@@1", film("n@@@9@@@1", 90 * 60_000));
        table.get("n@@@9@@@1").forget();
        assertEquals("m1=41", cards());
        open("ai", TWO);
        assertEquals(START, at());
    }

    private static History film(String key, long duration) {
        History film = new History();
        film.setKey(key);
        film.setCid(1);
        film.setVodName("QA");
        film.setVodRemarks("第1集");
        film.setPosition(5);
        film.setDuration(duration);
        film.setCreateTime(1);
        return film;
    }

    /** With 45 on the other source and 40 episodes on the next, the place of before is not dug up. */
    @Test
    public void aRowPutAsideIsNoPlaceToGoOnFrom() throws Exception {
        open("ai", ONE);
        watch(3, 60_000);
        goesOnWith("m", "1");
        watch(60, 50_000);
        leave();
        page("n", "1");
        controller.onDetailResult(new VodDetailResult(key, id, Result.vod(title(key, id, 40))));
        assertEquals(C.TIME_UNSET, state.getHistory().getPosition());
    }

    @Test
    public void theyAreInTheListForTheUserToPick() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        leave();
        open("ai", TWO);
        watch(7, 30_000);
        goesOnWith("m", "1");
        watch(9, 20_000);
        leave();
        open("m", "1");
        play();
        fails();
        found(title("ai", ONE, 0), title("ai", TWO, 0));
        controller.onSearchFinished();
        assertEquals("none of them by itself", "m", key);
        assertEquals(2, state.getSources().size());
        controller.selectSource(state.getSources().get(1));
        opens();
        assertEquals("7/30000", at());
    }

    /** Two sources of 短剧漫剧: the second one goes on with the first one's title, not with its namesake. */
    @Test
    public void anotherSourceOfThoseInBetweenChangesNothing() throws Exception {
        sites(new ArrayList<>(List.of(site("ai", "csp_AiDj"), site("aj", "csp_AiDjGuard"), site("m", "csp_M"))));
        open("ai", TWO);
        watch(7, 30_000);
        leave();
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("aj", "5");
        assertEquals("40/60000", at());
        fails();
        found(title("ai", TWO, 0), title("m", "1", 0));
        assertEquals("m", key);
        opens();
        assertEquals("40/60000", at());
        pick("ai", TWO);
        opens();
        assertEquals("7/30000", at());
    }

    /** Its source was taken out of the configuration: two of its titles are not made one by that. */
    @Test
    public void titlesOfASourceThatIsGoneAreNotDeleted() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        leave();
        open("ai", TWO);
        watch(7, 30_000);
        leave();
        sites(new ArrayList<>(List.of(site("m", "csp_M"))));
        open("m", "1");
        play();
        watch(2, 1_000);
        leave();
        assertEquals("ai81=40 ai93=7 m1=2", cards());
    }

    /** The source of a card has nothing, and the search finds only the other one: the page's wait for a next source is not ended. */
    @Test
    public void aNamesakeAloneIsNoSourceToWaitFor() throws Exception {
        open("ai", TWO);
        watch(7, 30_000);
        leave();
        open("ai", ONE);
        watch(40, 60_000);
        leave();
        page("ai", ONE);
        hasNothing();
        told.clear();
        found(title("ai", TWO, 0));
        assertFalse(told.contains("onSearchResult"));
        found(title("m", "1", 0));
        assertTrue(told.contains("onSearchResult"));
    }

    /** Its length is known while it loads, and then it is left: it has not played. */
    @Test
    public void aFilmThatOnlyLoadedTakesNoCardAway() throws Exception {
        open("n", "1");
        watch(7, 60_000);
        pick("m", "1");
        opens();
        Result result = new Result();
        result.setUrl("http://127.0.0.1/m");
        controller.onPlaybackResult(new PlaybackResult<>(requests.get(requests.size() - 1), result));
        position = 60_000;
        controller.onTimeChanged(now += 10_000, position, duration);
        leave();
        assertEquals("n1=7", cards());
    }

    /** Picked by hand, of the same name, with ten episodes: the 30th of the other one stays. */
    @Test
    public void aRemakeWithFewerEpisodesTakesNoCardAway() throws Exception {
        open("n", "1");
        watch(30, 60_000);
        pick("m", "1");
        controller.onDetailResult(new VodDetailResult(key, id, Result.vod(title(key, id, 10))));
        duration = 25 * 60_000;
        play();
        watch(2, 1_000);
        leave();
        assertEquals("m1=2 n1=30", cards());
    }

    /** A source gives the title a new id before it has played: its older record goes over to that. */
    @Test
    public void aRecordGoesOverToANewId() throws Exception {
        duration = 20 * 60_000;
        open("m", "1");
        play();
        watch(3, 9_000);
        leave();
        duration = EPISODE_MS;
        open("n", "1");
        watch(7, 60_000);
        pick("m", "1");
        opens();
        controller.updateVod(title("m", "2", 60));
        assertEquals("2", id);
        leave();
        assertEquals("m2=3 n1=7", cards());
    }

    /** The second source of 短剧漫剧 is opened by its own card another day: it is still the first one's title. */
    @Test
    public void anotherSourceOfThoseIsKnownToBeOfTheFirst() throws Exception {
        sites(new ArrayList<>(List.of(site("ai", "csp_AiDj"), site("aj", "csp_AiDjGuard"), site("m", "csp_M"))));
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("aj", "5");
        watch(41, 5_000);
        leave();
        open("aj", "5");
        play();
        fails();
        found(title("ai", TWO, 0), title("m", "1", 0));
        assertEquals("m", key);
    }

    /** 倒序 was on when m was watched. It has no episode 30, and the page goes on to the next source at once. */
    @Test
    public void aSourceWithItsListTurnedRoundIsPassedOver() throws Exception {
        duration = 25 * 60_000;
        open("m", "1");
        controller.setRevSort(true);
        watch(2, 1_000);
        leave();
        duration = EPISODE_MS;
        open("n", "1");
        watch(30, 60_000);
        fails();
        found(title("m", "1", 0), title("n", "2", 0));
        assertEquals("m", key);
        controller.onDetailResult(new VodDetailResult(key, id, Result.vod(title(key, id, 10))));
        assertEquals("n2", key + id);
        opens();
        assertEquals("30/60000", at());
    }

    /** Pressed on the first one's page, and its kept copy answers at once: that the first one exists is known by then. */
    @Test
    public void theOtherOneOpenedAtOnceTakesNothingEither() throws Exception {
        open("m", "1");
        play();
        watch(45, 50_000);
        leave();
        open("ai", ONE);
        assertEquals("as ever, by the name", "45/50000", at());
        pick("ai", TWO);
        opens();
        assertEquals(START, at());
    }

    /** Another source's card may be of either, and so may that of a second source of 短剧漫剧: by itself it does not go there. */
    @Test
    public void ofTwoNoneIsGuessed() throws Exception {
        sites(new ArrayList<>(List.of(site("ai", "csp_AiDj"), site("aj", "csp_AiDjGuard"), site("m", "csp_M"), site("n", "csp_N"))));
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("m", "1");
        watch(41, 5_000);
        leave();
        open("ai", TWO);
        watch(7, 30_000);
        goesOnWith("aj", "5");
        watch(8, 5_000);
        leave();
        open("m", "1");
        play();
        fails();
        found(title("aj", "5", 0), title("n", "1", 0));
        assertEquals("n", key);
    }

    /** The id the source gives it now is one that is only known to exist. */
    @Test
    public void aRecordTakesTheIdOfAMark() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        leave();
        page("ai", TWO);
        hasNothing();
        pick("m", "1");
        opens();
        leave();
        new VodHistoryPolicy().replaceKey(History.find(1, "ai@@@81@@@1"), "ai@@@93@@@1");
        assertEquals("ai93=40", settledCards());
    }

    /** m has the card of the first one's episode 45. Tried for the second one and never played, it keeps it. */
    @Test
    public void aSourceTriedAndNeverPlayedKeepsItsCard() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        goesOnWith("m", "1");
        watch(45, 50_000);
        leave();
        page("ai", TWO);
        hasNothing();
        found(title("m", "1", 0), title("n", "1", 0));
        assertEquals("m", key);
        opens();
        fails();
        assertEquals("n", key);
        opens();
        play();
        watch(2, 1_000);
        leave();
        assertEquals("ai81=40 m1=45 n1=2", cards());
    }

    /** Any title: picked with fewer episodes than the one in hand, and left again before it played. */
    @Test
    public void soDoesOneWithFewerEpisodesOnTheWayThereAndBack() throws Exception {
        duration = 25 * 60_000;
        open("m", "1");
        play();
        watch(3, 9_000);
        leave();
        duration = 45 * 60_000;
        open("n", "1");
        watch(30, 60_000);
        pick("m", "1");
        controller.onDetailResult(new VodDetailResult(key, id, Result.vod(title(key, id, 10))));
        goesOnWith("n", "1");
        watch(31, 1_000);
        leave();
        assertEquals("m1=3 n1=31", cards());
    }

    /** Two sources of 短剧漫剧: what the second has of the name is the first one's title. The other one, picked by hand, leaves it alone. */
    @Test
    public void theOtherOneDoesNotTakeTheSecondSourcesPlace() throws Exception {
        sites(new ArrayList<>(List.of(site("ai", "csp_AiDj"), site("aj", "csp_AiDjGuard"), site("m", "csp_M"))));
        open("aj", "5");
        play();
        watch(38, 60_000);
        leave();
        open("ai", ONE);
        assertEquals("38/60000", at());
        pick("ai", TWO);
        opens();
        watch(14, 3_000);
        fails();
        found(title("aj", "5", 0), title("m", "1", 0));
        assertEquals("m", key);
        opens();
        play();
        watch(15, 1_000);
        leave();
        assertTrue(cards(), cards().contains("aj5=38"));
    }

    /** m's card can be of either, and the second source has not been to the history yet: not that one by itself. */
    @Test
    public void ofTwoNoneIsGuessedWithoutARowEither() throws Exception {
        sites(new ArrayList<>(List.of(site("ai", "csp_AiDj"), site("aj", "csp_AiDjGuard"), site("m", "csp_M"), site("n", "csp_N"))));
        open("ai", ONE);
        watch(40, 60_000);
        leave();
        open("ai", TWO);
        watch(7, 30_000);
        goesOnWith("m", "1");
        watch(8, 5_000);
        leave();
        open("m", "1");
        play();
        fails();
        found(title("aj", "5", 0), title("n", "1", 0));
        assertEquals("n", key);
    }

    /** A configuration being loaded anew, or another one in its place: nobody can tell which source is which. */
    @Test
    public void withoutTheSourcesAtHandNothingOfThatNameIsDeleted() throws Exception {
        open("ai", TWO);
        watch(7, 30_000);
        leave();
        open("ai", ONE);
        watch(40, 60_000);
        sites(null);
        leave();
        assertEquals("ai81=40 ai93=7", cards());
    }

    @Test
    public void twoVersionsOnAnotherSourceShareTheirPlaceAsBefore() throws Exception {
        open("m", "1");
        play();
        watch(7, 30_000);
        leave();
        open("m", "2");
        assertEquals("7/30000", at());
        play();
        watch(8, 30_000);
        leave();
        assertEquals("m2=8", cards());
        assertEquals("nothing is put aside", 1, table.size());
    }

    /** Any title: its card went as soon as another source was tried, and when none of them played it had none. */
    @Test
    public void aTitleKeepsItsCardUntilAnotherSourceHasPlayed() throws Exception {
        open("n", "1");
        play();
        watch(7, 30_000);
        pick("m", "1");
        opens();
        assertEquals("7/30000", at());
        written();
        assertEquals("n1=7", cards());
        play();
        position = 31_000;
        controller.onTimeChanged(now += 10_000, position, duration);
        leave();
        assertEquals("m1=7", cards());
    }

    /**
     * Anything a user can do, in any order. The place tells whose it is: its last digit is 1 or 2 for the two dramas, 0 when
     * it was watched on another source opened by itself. Neither is ever opened where the other one was left.
     */
    @Test
    public void inNoOrderDoTheyMix() throws Exception {
        for (int seed = 0; seed < 1500; seed++) {
            Random random = new Random(seed);
            StringBuilder steps = new StringBuilder("seed " + seed);
            table.clear();
            for (int visit = 0; visit < 7; visit++) {
                searches.clear();
                String site = random.nextInt(3) == 0 ? "m" : "ai", title = site.equals("m") ? "1" : random.nextBoolean() ? ONE : TWO;
                steps.append(" | ").append(site).append(title);
                page(site, title);
                boolean empty = random.nextInt(5) == 0;
                int whose = site.equals("m") ? 0 : title.equals(ONE) ? 1 : 2;
                History row = table.get(site + "@@@" + title + "@@@1");
                if (empty) {
                    // Tried before and never played there: what another source has can be of either.
                    if (row != null && row.getDuration() <= 0) whose = 0;
                    hasNothing();
                    steps.append(" empty");
                } else {
                    opens();
                    if (whose == 0) whose = Math.max(0, tag());
                    else assertTrue(steps + " -> " + at(), tag() <= 0 || tag() == whose);
                }
                for (int step = random.nextInt(5); step > 0; step--) {
                    int what = random.nextInt(4);
                    if (what == 0 && state.hasFlags()) {
                        int episode = 1 + random.nextInt(50);
                        duration = random.nextBoolean() ? EPISODE_MS : 20 * 60_000;
                        watch(episode, (1 + random.nextInt(9000)) * 10L + whose);
                        steps.append(" play").append(at());
                    } else if (what == 1) {
                        String[] to = List.of("m:1", "n:1", "ai:" + ONE, "ai:" + TWO).get(random.nextInt(4)).split(":");
                        steps.append(" pick ").append(to[0]).append(to[1]);
                        pick(to[0], to[1]);
                        if (random.nextInt(4) == 0) {
                            hasNothing();
                            steps.append(" empty");
                            continue;
                        }
                        opens();
                        int own = to[0].equals("ai") ? to[1].equals(ONE) ? 1 : 2 : 0;
                        if (own != 0) {
                            assertTrue(steps + " -> " + at(), tag() <= 0 || tag() == own);
                            whose = own;
                        } else if (whose != 0) assertTrue(steps + " -> " + at(), tag() <= 0 || tag() == whose);
                        else whose = Math.max(0, tag());
                    } else if (what == 2 && state.hasFlags()) {
                        opens();
                        steps.append(" again");
                        assertTrue(steps + " -> " + at(), tag() <= 0 || whose == 0 || tag() == whose);
                    } else if (what == 3 && state.hasFlags()) {
                        play();
                        steps.append(" address");
                    }
                }
                leave();
                steps.append(" => ").append(cards());
                if (random.nextInt(8) == 0 && !new Rows().find(1, 0).isEmpty()) {
                    History card = new Rows().find(1, 0).get(0);
                    card.forget();
                    steps.append(" delete ").append(card.getSiteKey()).append(card.getVodId());
                }
            }
        }
    }

    private int tag() {
        long position = state.getHistory().getPosition();
        return position <= 0 ? -1 : (int) (position % 10);
    }

    /** The media browser of a car makes its histories itself. */
    @Test
    public void aHistoryMadeElsewhereKeepsThemApartToo() throws Exception {
        open("ai", ONE);
        watch(40, 60_000);
        leave();
        History made = new History();
        made.setKey("ai@@@" + TWO + "@@@1");
        made.setCid(1);
        made.setVodName("QA");
        made.findEpisode(title("ai", TWO, 60).getFlags());
        assertEquals("第1集", made.getVodRemarks());
        made.setPosition(1_000);
        made.setDuration(EPISODE_MS);
        made.setCreateTime(now += 10_000);
        new VodHistoryPolicy().save(made);
        written();
        assertEquals("ai81=40 ai93=1", cards());
    }

    /** As the database keeps them: rows of its own, by the time they were last watched. */
    private final class Rows extends HistoryDao {
        private List<History> all() {
            synchronized (table) {
                return table.values().stream().map(History::copy).sorted(Comparator.comparingLong(History::getCreateTime).reversed()).toList();
            }
        }
        @Override public List<History> findAll() { return all(); }
        @Override public List<History> find(int cid, long time) { return all().stream().filter(row -> row.getCid() == cid && row.getCreateTime() > time).toList(); }
        @Override public History find(int cid, String key) { return all().stream().filter(row -> row.getCid() == cid && row.getKey().equals(key)).findFirst().orElse(null); }
        @Override public List<History> findByName(int cid, String name) { return all().stream().filter(row -> row.getCid() == cid && row.getVodName().equals(name)).toList(); }
        @Override public List<History> findElsewhere(int cid, String name, long time) { return all().stream().filter(row -> row.getCid() != cid && row.getCreateTime() >= time && row.getVodName() != null && row.getVodName().contains(name)).toList(); }
        @Override public void delete(int cid, String key) { table.remove(key); }
        @Override public void delete(int cid) { table.clear(); }
        @Override public void delete() { table.clear(); }
        @Override public Long insert(History item) { return table.putIfAbsent(item.getKey(), item.copy()) == null ? 1L : -1L; }
        @Override public List<Long> insert(List<History> items) { return List.of(); }
        @Override public void update(History item) { table.put(item.getKey(), item.copy()); }
        @Override public void update(List<History> items) {}
    }

    private static final class Tracks extends TrackDao {
        @Override public List<Track> find(String key) { return List.of(); }
        @Override public Long insert(Track item) { return 1L; }
        @Override public List<Long> insert(List<Track> items) { return List.of(); }
        @Override public void update(Track item) {}
        @Override public void update(List<Track> items) {}
        @Override public void delete(String key) {}
    }

    private static final class Keeps extends KeepDao {
        @Override public List<Keep> findAll() { return List.of(); }
        @Override public List<Keep> getVod() { return List.of(); }
        @Override public List<Keep> getLive() { return List.of(); }
        @Override public Keep find(int cid, String key) { return null; }
        @Override public Keep find(String key) { return null; }
        @Override public Long insert(Keep item) { return 1L; }
        @Override public List<Long> insert(List<Keep> items) { return List.of(); }
        @Override public void update(Keep item) {}
        @Override public void update(List<Keep> items) {}
        @Override public void delete(String key) {}
        @Override public void delete(int cid, String key) {}
        @Override public void delete(int cid) {}
        @Override public void delete() {}
    }

    private final class Database extends AppDatabase {
        private final HistoryDao histories = new Rows();
        private final TrackDao tracks = new Tracks();
        @Override public HistoryDao getHistoryDao() { return histories; }
        @Override public TrackDao getTrackDao() { return tracks; }
        @Override public KeepDao getKeepDao() { return new Keeps(); }
        @Override public SiteDao getSiteDao() { return null; }
        @Override public LiveDao getLiveDao() { return null; }
        @Override public ConfigDao getConfigDao() { return null; }
        @Override public DeviceDao getDeviceDao() { return null; }
        @Override protected InvalidationTracker createInvalidationTracker() { return null; }
        @Override public void clearAllTables() {}
    }
}
