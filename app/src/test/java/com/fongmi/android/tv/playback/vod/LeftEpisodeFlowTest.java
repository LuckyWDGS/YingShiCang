package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.playback.PlaybackResult;

import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** An episode left by hand and gone back to, and 播完本集停, through the controller with a stand-in page. */
public class LeftEpisodeFlowTest {

    private static final long MINUTE = 60_000, EPISODE = 45 * MINUTE;

    private boolean kept;
    private String key = "ai";
    private String id = "1";
    // The player: 0 while nothing plays.
    private long position;
    private long startedAt = -1;
    // The player keeps the last film's place after a stop, as Exo does; empty: no address in hand, one of a web page is looked for.
    private boolean stopped, empty, parsed;
    private boolean seekable = true;
    private Runnable later;
    private int stops, stopsTold;
    // What the source says of every address itself.
    private Long told;
    private int noNext;
    private int replays;
    private final List<String> asked = new ArrayList<>();
    private final List<History> elsewhere = new ArrayList<>();
    private final List<String> seasons = new ArrayList<>();
    private final List<VodPlayRequest> requests = new ArrayList<>();
    private final List<String> lookups = new ArrayList<>();
    private final VodPlaybackState state = new VodPlaybackState();
    private final History history = new History();

    private final VodPlaybackHost page = (VodPlaybackHost) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{VodPlaybackHost.class}, (proxy, method, args) -> {
        switch (method.getName()) {
            case "getVodKey": return key;
            case "getVodId": return id;
            case "getVodName": return "反向拿捏第1季";
            case "getHistoryKey": return key + "@@@" + id + "@@@0";
            case "isSiteChangeable", "hasPlaybackSession", "linksSeasons", "asksElsewhere": return true;
            case "canTrackPlaybackProgress": return !stopped && position > 0;
            case "isPlayerReadyToSeek": return seekable;
            case "getPlayerPosition": return position;
            case "getPlayerDuration": return position > 0 ? EPISODE : 0L;
            case "stopPlaybackForRefresh": stopped = true; empty = true; return null;
            case "startPlayback":
                startedAt = Math.max(0, (Long) args[2]);
                stopped = false;
                empty = parsed;
                if (!parsed) position = startedAt;
                return null;
            case "onEpisodeStop": stops++; return null;
            case "askElsewhere": asked.add(args[0] + " " + args[1] + " " + (Long) args[2] / MINUTE); return null;
            case "withdrawElsewhere": asked.add("withdrawn"); return null;
            case "renderStopAfter": stopsTold++; return null;
            case "schedule": later = (Runnable) args[0]; return null;
            case "unschedule": if (later == args[0]) later = null; return null;
            case "replay": position = (Long) args[0]; replays++; return null;
            case "isPlayerEmpty": return empty;
            case "resetPlaybackForError": stopped = true; empty = true; return null;
            case "showNoNext": noNext++; return null;
            case "openSeason": seasons.add((String) args[0]); return null;
            case "prepareSource": key = ((Vod) args[0]).getSiteKey(); id = ((Vod) args[0]).getId(); return null;
        }
        Class<?> type = method.getReturnType();
        return type == boolean.class ? false : type == int.class ? (Object) 0 : type == long.class ? 0L : type == String.class ? "" : null;
    });

    private final VodDataSource source = new VodDataSource() {
        @Override public String configUrl() { return "配置"; }
        @Override public void detailContent(String key, String id) {}
        @Override public void freshDetail(String key, String id) {}
        @Override public void playerContent(VodPlayRequest request) { requests.add(request); }
        @Override public void preloadContent(VodPlayRequest request) {}
        @Override public void searchContent(List<Site> sites, String keyword, boolean quick) {}
        @Override public void seasonContent(String key, String keyword) { lookups.add(keyword); }
    };

    private VodPlaybackController controller;

    private static final class Title extends Vod {
        private final String id;
        private String name;
        Title(String id, String name, Flag... lines) {
            this.id = id;
            this.name = name;
            getFlags().addAll(List.of(lines));
        }
        @Override public String getId() { return id; }
        @Override public String getName() { return name; }
        @Override public void setName(String name) { this.name = name; }
    }

    private final class Row extends VodHistoryPolicy {
        @Override public History findOrCreate(String key, int cid, String mark, Vod item) { history.setVodName(item.getName()); return history; }
        @Override Elsewhere.Place elsewhere(String key, int cid, String name, List<Flag> lines, Flag first) {
            return Elsewhere.find(key, cid, name, false, lines, first, elsewhere, 0);
        }
        @Override public boolean isWatched(String key, int cid, Vod item) { return false; }
        @Override public String wanted(String key, int cid, String mark, String name) { return ""; }
        @Override public boolean isDrama(int cid, String site) { return false; }
        @Override public List<String> dramasOf(String key, int cid, String name) { return List.of(); }
        @Override public History leftWith(String key, int cid, String name) { return null; }
        @Override public void save(History history) {}
        @Override public void save(History history, boolean exit) {}
        @Override public void saveCurrent(History history) {}
        @Override public void saveProgress(History history, boolean exit, long time, long position, long duration) { progress(position, duration); }
        @Override public void updateProgress(History history, long time, long position, long duration) { progress(position, duration); }
    }

    private void progress(long position, long duration) {
        if (duration <= 0) return;
        history.setPosition(position);
        history.setDuration(duration);
    }

    @Before
    public void setUp() {
        VodSeasons.forgetAll();
        controller = made();
        history.setKey("ai@@@1@@@0");
        history.setVodFlag("一");
        history.setVodRemarks("第5集");
        history.setPosition(C.TIME_UNSET);
        history.setDuration(C.TIME_UNSET);
        controller.checkId();
        opens(line("一", "第%d集", 8), line("二", "%02d", 8));
        plays();
    }

    private VodPlaybackController made() {
        return new VodPlaybackController(page, source, state, new Row(), () -> 1_000) {
            @Override MediaMetadata metadata(Episode episode) { return MediaMetadata.EMPTY; }
        };
    }

    private static Flag line(String name, String episode, int count) {
        Flag flag = new Flag(name);
        for (int i = 1; i <= count; i++) flag.getEpisodes().add(Episode.create(String.format(episode, i), name + "/" + i));
        return flag;
    }

    private void opens(Flag... lines) {
        Result detail = Result.vod(new Title(id, "反向拿捏第1季", lines));
        controller.onDetailResult(kept ? new VodDetailResult(key, id, detail, true) : new VodDetailResult(key, id, detail));
    }

    private String asked() {
        return requests.get(requests.size() - 1).getId();
    }

    /** The address in hand comes and its film begins where it is told to. */
    private void plays() {
        comes();
        empty = false;
        controller.playbackReady();
        position = Math.max(1, startedAt);
    }

    /** The address in hand comes; one of a web page is searched for first. */
    private void comes() {
        Result result = new Result();
        result.setUrl("http://127.0.0.1/" + requests.size());
        if (told != null) result.setPosition(told);
        controller.onPlaybackResult(new PlaybackResult<>(requests.get(requests.size() - 1), result));
    }

    private void reaches(long time) {
        position = time;
        controller.onTimeChanged(1, position, EPISODE);
    }

    private void ends() {
        reaches(EPISODE);
        controller.playbackEnded();
    }

    @Test
    public void nextByMistakeAndBackGoesOnWhereItWas() {
        assertEquals("一/5", asked());
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        plays();
        assertEquals("一/6", asked());
        assertEquals("the next one begins", 0, startedAt);
        reaches(3_000);
        controller.prevEpisode(true);
        plays();
        assertEquals("一/5", asked());
        assertEquals(20 * MINUTE, startedAt);
        controller.nextEpisode(true);
        plays();
        assertEquals("also the one left after three seconds", 3_000, startedAt);
    }

    @Test
    public void aCardPressedCountsAsWell() {
        reaches(20 * MINUTE);
        controller.selectEpisode(state.getFlag().getEpisodes().get(0));
        plays();
        assertEquals("一/1", asked());
        assertEquals(0, startedAt);
        controller.selectEpisode(state.getFlag().getEpisodes().get(4));
        plays();
        assertEquals("一/5", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    @Test
    public void episodesPassedOverHaveNoPlaceAndTakeNoneAway() {
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        controller.nextEpisode(true);
        controller.prevEpisode(true);
        controller.prevEpisode(true);
        plays();
        assertEquals("一/5", asked());
        assertEquals(20 * MINUTE, startedAt);
        controller.nextEpisode(true);
        plays();
        assertEquals(0, startedAt);
    }

    @Test
    public void aSourceThatSaysZeroWithEveryAddressDoesNotTakeThePlace() {
        told = 0L;
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        plays();
        controller.prevEpisode(true);
        plays();
        assertEquals("一/5", asked());
        assertEquals(20 * MINUTE, startedAt);
        opensNew("第7集", 20 * MINUTE, line("一", "第%d集", 8));
        controller.answerElsewhere(true);
        plays();
        assertEquals(20 * MINUTE, startedAt);
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        controller.answerElsewhere(true);
        plays();
        assertEquals(20 * MINUTE, startedAt);
    }

    /** The line it was left on is dead by now: on the next one it goes on there as well. */
    @Test
    public void onTheLineItIsPassedToItGoesOnThereAsWell() {
        told = 0L;
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        plays();
        controller.prevEpisode(true);
        for (int i = 0; i < 4 && asked().startsWith("一"); i++) {
            comes();
            controller.playbackError("x");
        }
        assertEquals("二/5", asked());
        plays();
        assertEquals(20 * MINUTE, startedAt);
        ends();
        plays();
        assertEquals("what follows by itself begins", 0, startedAt);
    }

    @Test
    public void theFifthEpisodeOfTheSecondSeasonIsNotTheSecond() {
        controller.reset();
        controller.checkId();
        Flag[] lines = {new Flag("一"), new Flag("二")};
        for (String name : List.of("第2季第5集", "第2季第6集")) lines[0].getEpisodes().add(Episode.create(name, "一/" + name));
        for (String name : List.of("第2季第5集", "第2季第6集")) lines[1].getEpisodes().add(Episode.create(name, "二/" + name));
        history.setVodRemarks("第2季第5集");
        opens(lines);
        plays();
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        plays();
        controller.pickFlag(new Flag("二"));
        plays();
        reaches(5_000);
        controller.prevEpisode(true);
        plays();
        assertEquals("二/第2季第5集", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    /** The line picked lacks the episode and says nothing of a place: the time reached was given to its nearest one. */
    @Test
    public void onALineWithoutTheEpisodeAnotherOneBegins() {
        opensAgain("第5集", line("一", "第%d集", 8), line("短", "第%d集", 4));
        reaches(20 * MINUTE);
        controller.setStopAfter(true);
        controller.pickFlag(new Flag("短"));
        plays();
        assertEquals("短/4", asked());
        assertEquals(0, startedAt);
        assertFalse("it was for the fifth", controller.isStopAfter());
        reaches(5_000);
        controller.pickFlag(new Flag("一"));
        controller.selectEpisode(state.getFlag().getEpisodes().get(4));
        plays();
        assertEquals("一/5", asked());
        assertEquals("where that one was left", 20 * MINUTE, startedAt);
    }

    @Test
    public void norOfOneWithTheSeasonInItsName() {
        opensAgain("第2季第5集", line("一", "第2季第%d集", 8), line("短", "第2季第%d集", 4));
        reaches(20 * MINUTE);
        controller.setStopAfter(true);
        controller.pickFlag(new Flag("短"));
        plays();
        assertEquals("短/4", asked());
        assertEquals(0, startedAt);
        assertFalse(controller.isStopAfter());
        opensAgain("S01E05", one("一", "S01E05"), one("二", "S02E05"));
        reaches(20 * MINUTE);
        controller.pickFlag(new Flag("二"));
        plays();
        assertEquals("二/S02E05", asked());
        assertEquals("another season", 0, startedAt);
    }

    /** Gone back to and not playing yet: a line that has another episode only knows its place itself. */
    @Test
    public void thePlaceGoneBackToIsNotAnotherEpisodes() {
        opensAgain("第5集", line("一", "第%d集", 8), new Flag("四") {{ getEpisodes().add(Episode.create("第4集", "四/4")); }});
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        plays();
        controller.prevEpisode(true);
        told = 3 * MINUTE;
        controller.pickFlag(new Flag("四"));
        plays();
        assertEquals("四/4", asked());
        assertEquals(3 * MINUTE, startedAt);
    }

    /** A film is called anything on another line. */
    @Test
    public void aFilmKeepsItsTimeOnAnotherLine() {
        for (String[] names : new String[][]{{"正片", "HD"}, {"HD 1080P", "720P"}, {"1", "国语版"}}) {
            opensAgain(names[0], one("一", names[0]), one("二", names[1]));
            reaches(20 * MINUTE);
            controller.pickFlag(new Flag("二"));
            plays();
            assertEquals("二/" + names[1], asked());
            assertEquals(20 * MINUTE, startedAt);
        }
    }

    @Test
    public void theSecondHalfIsFoundOnAnotherLine() {
        opensAgain("第5集下", line("一", "第%d集", 4), new Flag("二") {{ for (String name : List.of("05上", "05下", "06上")) getEpisodes().add(Episode.create(name, "二/" + name)); }});
        state.getFlag().getEpisodes().add(Episode.create("第5集下", "一/第5集下"));
        controller.selectEpisode(state.getFlag().getEpisodes().get(4));
        plays();
        reaches(18 * MINUTE);
        controller.pickFlag(new Flag("二"));
        plays();
        assertEquals("二/05下", asked());
        assertEquals(18 * MINUTE, startedAt);
    }

    /** Every line of the source is dead by now, and another one, tried by itself, says 0 with every address. */
    @Test
    public void inTheSourceItIsPassedToItGoesOnThereAsWell() {
        told = 0L;
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        plays();
        controller.prevEpisode(true);
        Title other = new Title("9", "反向拿捏第1季");
        other.setSite(Site.get("other", "另一个"));
        controller.fallbackSource(other);
        opens(line("甲", "%02d", 8));
        plays();
        assertEquals("甲/5", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    /** Its credits led on; come back to, they do so once more. */
    @Test
    public void theCreditsLeadOnASecondTime() {
        history.setEnding(2 * MINUTE);
        reaches(EPISODE - MINUTE);
        assertEquals("一/6", asked());
        plays();
        controller.prevEpisode(true);
        plays();
        reaches(EPISODE - MINUTE);
        assertEquals("一/6", asked());
    }

    /** A page made anew (another font size) has a new controller on the same state. */
    @Test
    public void thePageMadeAnewKnowsItAsWell() {
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        plays();
        controller.setStopAfter(true);
        controller = made();
        assertTrue(controller.isStopAfter());
        controller.prevEpisode(true);
        plays();
        assertEquals("一/5", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    @Test
    public void oneLeftWhileItsWebPageWasSearchedHasNoPlace() {
        parsed = true;
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        comes();
        controller.nextEpisode(true);
        plays();
        reaches(5_000);
        controller.prevEpisode(true);
        comes();
        assertEquals("一/6", asked());
        assertEquals("it never played", 0, startedAt);
        controller.prevEpisode(true);
        comes();
        assertEquals("一/5", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    @Test
    public void aWebPageWithoutAnAddressDoesNotBringThePlaceOfTheEpisodeBefore() {
        parsed = true;
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        comes();
        controller.playbackError("x", true);
        comes();
        assertEquals("一/6", asked());
        assertEquals(0, startedAt);
    }

    @Test
    public void whatFollowsAnEpisodeThatIsOverStartsFromTheBeginning() {
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        plays();
        reaches(10 * MINUTE);
        controller.prevEpisode(true);
        plays();
        ends();
        plays();
        assertEquals("一/6", asked());
        assertEquals("although it was left at ten minutes", 0, startedAt);
        controller.prevEpisode(true);
        plays();
        assertEquals("watched to its end", 0, startedAt);
    }

    @Test
    public void anEpisodeLeftAtItsEndHasBeenWatched() {
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        plays();
        controller.prevEpisode(true);
        plays();
        reaches(EPISODE - 2_000);
        controller.nextEpisode(true);
        plays();
        controller.prevEpisode(true);
        plays();
        assertEquals(0, startedAt);
    }

    @Test
    public void anotherLineThatNamesTheEpisodeOtherwiseKnowsItsPlace() {
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        plays();
        controller.pickFlag(new Flag("二"));
        plays();
        assertEquals("二/6", asked());
        controller.prevEpisode(true);
        plays();
        assertEquals("二/5", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    @Test
    public void theFifthEpisodeOfAnotherSeasonIsAnotherOne() {
        controller.reset();
        controller.checkId();
        Flag one = new Flag("一");
        for (String name : List.of("S01E05", "S01E06", "S02E05")) one.getEpisodes().add(Episode.create(name, "一/" + name));
        history.setVodRemarks("S01E05");
        opens(one);
        plays();
        reaches(20 * MINUTE);
        controller.selectEpisode(one.getEpisodes().get(2));
        plays();
        assertEquals("一/S02E05", asked());
        assertEquals(0, startedAt);
    }

    @Test
    public void theTitleOpenedAnewOrInAnotherSourceKnowsNothingOfIt() {
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        plays();
        reaches(2 * MINUTE);
        Title other = new Title("9", "反向拿捏第1季");
        other.setSite(Site.get("other", "另一个"));
        controller.selectSource(other);
        opens(line("甲", "第%d集", 8));
        plays();
        assertEquals("甲/6", asked());
        controller.prevEpisode(true);
        plays();
        assertEquals("甲/5", asked());
        assertEquals(0, startedAt);
        reaches(20 * MINUTE);
        controller.nextEpisode(true);
        controller.reset();
        controller.checkId();
        opens(line("甲", "第%d集", 8));
        controller.prevEpisode(true);
        plays();
        assertEquals("甲/5", asked());
        assertEquals(0, startedAt);
    }

    @Test
    public void theEpisodeEndsAndNothingFollows() {
        controller.setStopAfter(true);
        int before = requests.size();
        ends();
        assertEquals(1, stops);
        assertEquals("nothing is asked for", before, requests.size());
        assertFalse("for this one episode only", controller.isStopAfter());
        controller.nextEpisode(true);
        plays();
        assertEquals("一/6", asked());
        ends();
        assertEquals("the ones after it follow each other as ever", "一/7", asked());
        assertEquals(1, stops);
    }

    @Test
    public void atItsCreditsItIsNotOverYet() {
        history.setEnding(2 * MINUTE);
        controller.setStopAfter(true);
        reaches(EPISODE - MINUTE);
        assertEquals("一/5", asked());
        assertEquals(0, stops);
        assertTrue(controller.isStopAfter());
        ends();
        assertEquals(1, stops);
        assertEquals("一/5", asked());
    }

    @Test
    public void takenBackDuringTheCreditsTheNextOneFollowsAtOnce() {
        history.setEnding(2 * MINUTE);
        controller.setStopAfter(true);
        reaches(EPISODE - MINUTE);
        controller.setStopAfter(false);
        reaches(EPISODE - MINUTE + 1_000);
        assertEquals("一/6", asked());
        assertEquals(0, stops);
    }

    /** Played again from its beginning, by a seek: its credits lead on this time. */
    @Test
    public void playedAgainItsCreditsLeadOnAsEver() {
        history.setEnding(2 * MINUTE);
        controller.setStopAfter(true);
        reaches(EPISODE - MINUTE);
        ends();
        assertEquals(1, stops);
        reaches(MINUTE);
        reaches(EPISODE - MINUTE);
        assertEquals("一/6", asked());
    }

    @Test
    public void anEpisodePickedByHandEndsIt() {
        controller.setStopAfter(true);
        controller.nextEpisode(true);
        assertFalse(controller.isStopAfter());
        assertEquals("the button says so", 1, stopsTold);
        controller.setStopAfter(true);
        controller.selectEpisode(state.getFlag().getEpisodes().get(0));
        assertFalse(controller.isStopAfter());
        controller.setStopAfter(true);
        int before = stopsTold;
        controller.reset();
        assertFalse(controller.isStopAfter());
        assertEquals("nor does the button over the season that follows", before + 1, stopsTold);
    }

    @Test
    public void onTheSameEpisodeOfAnotherLineItStays() {
        controller.setStopAfter(true);
        controller.pickFlag(new Flag("二"));
        plays();
        assertEquals("二/5", asked());
        assertTrue(controller.isStopAfter());
    }

    @Test
    public void aSeasonBeingLookedUpAtTheCreditsDoesNotFollowEither() {
        controller.selectEpisode(state.getFlag().getEpisodes().get(7));
        plays();
        history.setEnding(2 * MINUTE);
        reaches(EPISODE - MINUTE);
        controller.setStopAfter(true);
        controller.onSeasonResult(new VodSeasonResult(key, lookups.get(lookups.size() - 1), List.of(new Title("1", "反向拿捏第1季"), new Title("2", "反向拿捏第2季"))));
        assertTrue(seasons.isEmpty());
        ends();
        assertTrue(seasons.isEmpty());
        assertEquals(1, stops);
        assertEquals("and nothing is said of a last episode", 0, noNext);
    }

    private static Flag one(String line, String name) {
        Flag flag = new Flag(line);
        flag.getEpisodes().add(Episode.create(name, line + "/" + name));
        return flag;
    }

    private void opensAgain(String remarks, Flag... lines) {
        controller.reset();
        history.setVodFlag(lines[0].getFlag());
        history.setVodRemarks(remarks);
        history.setPosition(C.TIME_UNSET);
        history.setDuration(C.TIME_UNSET);
        position = 0;
        stopped = empty = true;
        controller.checkId();
        opens(lines);
        plays();
    }

    /** The page is made anew: its history comes from the row, which has nothing of what was just chosen. */
    private void pageMadeAnew() {
        history.setPosition(C.TIME_UNSET);
        history.setDuration(C.TIME_UNSET);
        controller = made();
        controller.checkId();
        // The answer in hand is given to it again.
        opens(state.getFlags().toArray(new Flag[0]));
    }

    /** Opened anew, never watched here; under another configuration it was. */
    private void opensNew(String watched, long position, Flag... lines) {
        History row = new History();
        row.setKey("there@@@5@@@2");
        row.setCid(2);
        row.setVodName("反向拿捏第1季");
        row.setVodRemarks(watched);
        row.setPosition(position);
        row.setDuration(EPISODE);
        row.setCreateTime(1);
        elsewhere.clear();
        elsewhere.add(row);
        controller.reset();
        history.setVodRemarks(lines[0].getEpisodes().get(0).getName());
        history.setPosition(C.TIME_UNSET);
        history.setDuration(C.TIME_UNSET);
        this.position = 0;
        stopped = empty = true;
        asked.clear();
        controller.checkId();
        opens(lines);
    }

    @Test
    public void goingOnFromAnotherConfigurationOpensItsEpisodeAtItsTime() {
        opensNew("第7集", 20 * MINUTE, line("一", "第%d集", 8), line("二", "%02d", 8));
        assertEquals(List.of("7 第7集 20"), asked);
        assertEquals("the first one loads meanwhile", "一/1", asked());
        plays();
        reaches(4_000);
        controller.answerElsewhere(true);
        plays();
        assertEquals("一/7", asked());
        assertEquals(20 * MINUTE, startedAt);
        assertEquals("asked once", 1, asked.size());
        controller.answerElsewhere(true);
        assertEquals("一/7", asked());
    }

    @Test
    public void onAnotherLineAsWell() {
        opensNew("第7集", 20 * MINUTE, line("一", "第%d集", 3), line("二", "%02d", 8));
        controller.answerElsewhere(true);
        plays();
        assertEquals("二/7", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    @Test
    public void aFilmGoesOnInPlace() {
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        assertEquals(List.of("0  20"), asked);
        int before = requests.size();
        controller.answerElsewhere(true);
        plays();
        assertEquals("answered before the address had come", 20 * MINUTE, startedAt);
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        plays();
        reaches(4_000);
        controller.answerElsewhere(true);
        assertEquals(1, replays);
        assertEquals(20 * MINUTE, position);
        assertEquals("the address is not asked for again", before + 1, requests.size());
    }

    @Test
    public void aFilmsFileWithANumberInItsNameIsStillAFilm() {
        opensNew("复仇者联盟4.mkv", 20 * MINUTE, line("一", "复仇者联盟4.mkv", 1));
        assertEquals(List.of("0  20"), asked);
    }

    @Test
    public void anEpisodeWithoutANumberIsCalledByItsName() {
        Flag one = line("一", "第%d集", 3);
        one.getEpisodes().add(Episode.create("番外", "一/番外"));
        opensNew("番外", 20 * MINUTE, one);
        assertEquals(List.of("0 番外 20"), asked);
    }

    /** MPV forgets a seek that comes before its film is loaded. */
    @Test
    public void aFilmThatCannotBeSoughtYetIsStartedAgainAtThePlace() {
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        comes();
        seekable = false;
        int before = requests.size();
        controller.answerElsewhere(true);
        assertEquals(0, replays);
        assertEquals(before + 1, requests.size());
        plays();
        assertEquals(20 * MINUTE, startedAt);
    }

    /** An address its server refuses is asked for again after a pause. */
    @Test
    public void inThePauseBeforeARetryItIsAskedForAtOnce() {
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        for (int i = 0; i < 3 && later == null; i++) {
            comes();
            controller.playbackError("HTTP 403", false, true);
        }
        assertTrue("a retry waits", controller.isAddressAwaited() && later != null);
        int before = requests.size();
        controller.answerElsewhere(true);
        assertEquals("and does not come as well", null, later);
        assertEquals(before + 1, requests.size());
        plays();
        assertEquals(20 * MINUTE, startedAt);
    }

    @Test
    public void theSecondHalfOfAnEpisodeIsNotItsFirst() {
        opensNew("第5集下", 20 * MINUTE, new Flag("一") {{
            for (String name : List.of("第4集", "第5集上", "第6集")) getEpisodes().add(Episode.create(name, "一/" + name));
        }});
        assertTrue(asked.isEmpty());
        opensNew("第1集下", 20 * MINUTE, new Flag("一") {{
            for (String name : List.of("第1集上", "第1集下", "第2集")) getEpisodes().add(Episode.create(name, "一/" + name));
        }});
        plays();
        reaches(4_000);
        controller.answerElsewhere(true);
        plays();
        assertEquals("一/第1集下", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    /** It went on behind the question for as long as that took to read. */
    @Test
    public void fromTheBeginningMeansFromTheBeginning() {
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        plays();
        reaches(30_000);
        controller.answerElsewhere(false);
        assertEquals(1, replays);
        assertTrue("" + position, position <= 0);
    }

    /** The source has a place of its own, and its address is still on its way or its film still loading. */
    @Test
    public void fromTheBeginningAlsoBeforeItPlays() {
        told = 10 * MINUTE;
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        controller.answerElsewhere(false);
        plays();
        assertEquals(0, startedAt);
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        comes();
        assertEquals(10 * MINUTE, startedAt);
        controller.answerElsewhere(false);
        plays();
        assertEquals(0, startedAt);
        told = null;
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        comes();
        int before = requests.size();
        controller.answerElsewhere(false);
        assertEquals("it begins there anyway", before, requests.size());
    }

    /** Its web page is being searched: the place of the source had been handed over. */
    @Test
    public void fromTheBeginningAlsoWhileAWebPageIsSearched() {
        told = 10 * MINUTE;
        parsed = true;
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        comes();
        controller.answerElsewhere(false);
        plays();
        assertEquals(0, startedAt);
    }

    /** The kept copy's address was awaited for so long that the source's detail came first, with new ones; then the page was made anew. */
    @Test
    public void thePageMadeAnewFindsTheEpisodeUnderItsNewAddress() {
        opensNew("第7集", 20 * MINUTE, line("一", "第%d集", 8));
        controller.answerElsewhere(true);
        assertEquals("一/7", asked());
        history.setVodRemarks("第1集");
        history.setPosition(C.TIME_UNSET);
        history.setDuration(C.TIME_UNSET);
        controller = made();
        controller.checkId();
        Flag fresh = new Flag("一");
        for (int i = 1; i <= 8; i++) fresh.getEpisodes().add(Episode.create("第" + i + "集", "新/" + i));
        opens(fresh);
        plays();
        assertEquals("新/7", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    /** The line that plays lost the very episode it plays, which stays on the page for it; another line has it. */
    @Test
    public void anEpisodeKeptOnlyBecauseItPlaysIsNotGoneOnWith() {
        kept = true;
        opensNew("第1集", 20 * MINUTE, line("一", "第%d集", 8));
        kept = false;
        plays();
        reaches(4_000);
        Flag without = line("一", "第%d集", 8);
        without.getEpisodes().remove(0);
        opens(without, line("二", "第%d集", 8));
        assertEquals(1, asked.size());
        controller.answerElsewhere(true);
        plays();
        assertEquals("二/1", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    @Test
    public void backLeavesItAsItIs() {
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        plays();
        reaches(30_000);
        controller.leaveElsewhere();
        assertEquals(0, replays);
        controller.answerElsewhere(true);
        assertEquals("and the question is gone", 0, replays);
    }

    @Test
    public void whatWasAnsweredStandsWhenThePageIsMadeAnew() {
        told = 0L;
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        controller.answerElsewhere(true);
        pageMadeAnew();
        assertEquals("not asked again", 1, asked.size());
        plays();
        assertEquals(20 * MINUTE, startedAt);
        reaches(30 * MINUTE);
        assertEquals("a page made later stays where it is", null, state.goal);
    }

    @Test
    public void notAnsweredItIsAskedByThePageMadeAnew() {
        opensNew("第7集", 20 * MINUTE, line("一", "第%d集", 8));
        pageMadeAnew();
        assertEquals(List.of("7 第7集 20", "7 第7集 20"), asked);
        controller.answerElsewhere(true);
        plays();
        assertEquals("一/7", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    /** The line that plays from the kept copy is on the page, but the source has only another one by now. */
    @Test
    public void aLineTheSourceNoLongerHasIsNotGoneOnWith() {
        kept = true;
        opensNew("第7集", 20 * MINUTE, line("旧", "第%d集", 8));
        kept = false;
        plays();
        reaches(4_000);
        opens(line("新", "第%d集", 8));
        assertEquals(1, asked.size());
        controller.answerElsewhere(true);
        plays();
        assertEquals("新/7", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    @Test
    public void anotherSourceBeingLookedForDoesNotTakeOver() {
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        state.setSelectFirstSource(true);
        controller.answerElsewhere(true);
        assertFalse(state.isSelectFirstSource());
    }

    @Test
    public void halvesInAllTheirSpellings() {
        for (String name : List.of("第5集下", "第5集（下）", "第5集：下", "第5集（下半集）", "第05話（下）", "05下", "第五集（下）")) assertEquals(name, "下", Episode.part(name));
        for (String name : List.of("第5集", "05", "天下第5", "第5集 下一站", "正片")) assertEquals(name, "", Episode.part(name));
        opensNew("第五集（下）", 20 * MINUTE, one("一", "第五集（上）"));
        assertTrue("another half is no film", asked.isEmpty());
    }

    @Test
    public void theQuestionGoesWithItsEpisode() {
        kept = true;
        opensNew("第7集", 20 * MINUTE, line("一", "第%d集", 8));
        kept = false;
        plays();
        reaches(4_000);
        opens(line("乙", "第%d集", 5));
        assertEquals("the line that plays is kept, although the source has another now", List.of("7 第7集 20", "withdrawn"), asked);
    }

    @Test
    public void theLineThatPlaysIsStayedOn() {
        opensNew("第7集", 20 * MINUTE, line("一", "第%d集", 8), line("二", "第%d集", 8));
        for (int i = 0; i < 4 && asked().startsWith("一"); i++) {
            comes();
            controller.playbackError("x");
        }
        assertEquals("the first line is dead", "二/1", asked());
        plays();
        reaches(4_000);
        controller.answerElsewhere(true);
        plays();
        assertEquals("二/7", asked());
        assertEquals(20 * MINUTE, startedAt);
    }

    /** It plays from the kept copy of its detail, fails, and the source's own detail is waited for. */
    @Test
    public void thePlaceStandsAlsoWhileAFailureWaitsForTheDetail() {
        kept = true;
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        kept = false;
        plays();
        reaches(4_000);
        controller.playbackError("x");
        controller.answerElsewhere(true);
        opens(line("一", "HD", 1));
        comes();
        assertEquals(20 * MINUTE, startedAt);
    }

    @Test
    public void afterAFailureItIsAskedForAgainAndStartsThere() {
        opensNew("正片", 20 * MINUTE, line("一", "HD", 1));
        plays();
        reaches(4_000);
        controller.playbackError("x", true);
        plays();
        reaches(4_000);
        controller.playbackError("x", true);
        int before = requests.size();
        controller.answerElsewhere(true);
        assertEquals(before + 1, requests.size());
        plays();
        assertEquals(20 * MINUTE, startedAt);
    }

    @Test
    public void declinedOrLeftAloneNothingChanges() {
        opensNew("第7集", 20 * MINUTE, line("一", "第%d集", 8));
        controller.answerElsewhere(false);
        plays();
        assertEquals("一/1", asked());
        assertEquals(0, startedAt);
        opensNew("第7集", 20 * MINUTE, line("一", "第%d集", 8));
        plays();
        ends();
        assertEquals("the next one has begun: the question goes", List.of("7 第7集 20", "withdrawn"), asked);
        controller.answerElsewhere(true);
        assertEquals("一/2", asked());
    }

    @Test
    public void withAPlaceHereNothingIsAsked() {
        opensNew("第7集", 20 * MINUTE, line("一", "第%d集", 8));
        controller.reset();
        asked.clear();
        history.setCreateTime(1);
        history.setPosition(5_000);
        controller.checkId();
        opens(line("一", "第%d集", 8));
        assertTrue(asked.isEmpty());
    }
}
