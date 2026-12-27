package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;

import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.cloudlogin.DriveLogins;
import com.fongmi.android.tv.playback.PlaybackResult;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Opening a title and losing lines, through the controller with a stand-in screen and source. */
public class VodLineFlowTest {

    private static final String KEY = "site";
    private static final String ID = "1";

    private final List<VodPlayRequest> requests = new ArrayList<>();
    private final List<String> switched = new ArrayList<>();
    private final List<String> searches = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private final List<String> notices = new ArrayList<>();
    private final List<String> danmaku = new ArrayList<>();
    private final List<String> danmakuAwaited = new ArrayList<>();
    private int freshDetails;
    // As the database does once another source's history of the same title is saved.
    private boolean mergedAway;
    private final History saved = new History();
    private final VodPlaybackState state = new VodPlaybackState();
    private final java.util.Map<String, History> stored = new java.util.HashMap<>();
    private String key = KEY;
    private long now = 1_000;
    private int retried;
    private int quietRetries;
    private int spinners;
    private boolean changeable = true;
    private int details;
    private VodPlayRequest calledOff;
    // A film started on this page and not stopped since, failed or not (player().hasPlaySpec()).
    private boolean session;
    private int finished;
    private final List<String> reasons = new ArrayList<>();
    private Runnable scheduled;
    private long scheduledMs;
    private final List<String> switchReasons = new ArrayList<>();
    private int stops;
    private int cancelled;
    private List<Integer> seasonRow;
    private boolean fromCollect;
    private String pickedYear = "";
    // The configuration's address, whether it is there, and what waits for it: one at a time, as SiteViewModel.awaitConfig has it.
    private String config = "配置一";
    private boolean configReady = true;
    private Runnable configWait;
    private boolean preloading;
    private final List<VodPlayRequest> preloads = new ArrayList<>();
    private final List<Integer> drawnSources = new ArrayList<>();
    private VodDataSource source;
    private VodPlaybackController controller;
    private final SavedHistory policy = new SavedHistory();
    private final Screen screen = new Screen();

    @Before
    public void setUp() {
        DriveLogins.setScanned(Set.of("baidu")::contains);
        saved.setKey(KEY + "@@@" + ID + "@@@0");
        saved.setPosition(C.TIME_UNSET);
        source = new VodDataSource() {
            @Override public String configUrl() { return config; }
            @Override public int configId() { return numberOf(config); }
            @Override public void awaitConfig(Runnable ready) {
                configWait = configReady ? null : ready;
                if (configReady) ready.run();
            }
            // As VideoViewModel has it: the address under way is called off, and no answer to it comes.
            @Override public void detailContent(String key, String id) { details++; calledOff = requests.isEmpty() ? null : last(); }
            @Override public void freshDetail(String key, String id) { freshDetails++; }
            @Override public void playerContent(VodPlayRequest request) { requests.add(request); calledOff = null; }
            @Override public void preloadContent(VodPlayRequest request) { preloads.add(request); }
            @Override public void searchContent(List<Site> sites, String keyword, boolean quick) { searches.add(keyword); }
        };
        makePage();
        state.setDetailRequest(KEY, ID, config, numberOf(config));
    }

    /** What a page made anew has: a controller of its own over the state that was kept. */
    private void makePage() {
        controller = new VodPlaybackController(screen, source, state, policy, () -> now) {
            @Override MediaMetadata metadata(Episode episode) { return MediaMetadata.EMPTY; }
        };
    }

    @After
    public void tearDown() {
        DriveLogins.setScanned(null);
    }

    private static Flag line(String name, int episodes) {
        Flag flag = new Flag(name);
        for (int i = 1; i <= episodes; i++) flag.getEpisodes().add(Episode.create("第" + i + "集", name + "/" + i));
        return flag;
    }

    private static Flag line(String name, String... episodes) {
        Flag flag = new Flag(name);
        for (String episode : episodes) flag.getEpisodes().add(Episode.create(episode, name + "/" + episode));
        return flag;
    }

    /** The same line as the source answers it later: the same episode names under new addresses. */
    private static Flag fresh(String name, int episodes) {
        Flag flag = new Flag(name);
        for (int i = 1; i <= episodes; i++) flag.getEpisodes().add(Episode.create("第" + i + "集", "新/" + name + "/" + i));
        return flag;
    }

    private static Flag named(String line, String... names) {
        Flag flag = new Flag(line);
        for (int i = 0; i < names.length; i++) flag.getEpisodes().add(Episode.create(names[i], line + "/" + i));
        return flag;
    }

    /** Another source answers the fallback search with the same title. */
    private void otherSource(String site) {
        Vod vod = new Vod() {
            @Override public String getName() { return "QA"; }
            @Override public String getId() { return ID; }
        };
        vod.setSite(Site.get(site, site.toUpperCase()));
        Result result = new Result();
        result.setList(List.of(vod));
        controller.onSearchResult(result);
    }

    private void open(Flag... lines) {
        Vod vod = new Vod() {
            @Override public String getName() { return "QA"; }
            @Override public String getId() { return ID; }
        };
        vod.getFlags().addAll(List.of(lines));
        controller.onDetailResult(new VodDetailResult(key, ID, Result.vod(vod)));
    }

    /** The source has nothing under this address, or the configuration has no such source. */
    private void openNothing() {
        controller.onDetailResult(new VodDetailResult(key, ID, Result.empty()));
    }

    /** The copy kept from the last time the title was opened. */
    private void openCached(Flag... lines) {
        Vod vod = new Vod() {
            @Override public String getName() { return "QA"; }
            @Override public String getId() { return ID; }
        };
        vod.getFlags().addAll(List.of(lines));
        controller.onDetailResult(new VodDetailResult(key, ID, Result.vod(vod), true));
    }

    @Test
    public void aCachedAddressThatFailsWaitsForTheSourceAndIsAskedAgain() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10), line("线路二", 10));
        assertEquals("线路一/3", last().getId());
        addressFails();
        addressFails();
        addressFails();
        assertEquals("nothing changes line while the source's own detail is due", 1, requests.size());
        assertTrue(errors.isEmpty());
        open(line("线路一", 10), line("线路二", 10));
        assertEquals("the same episode is asked again", 2, requests.size());
        assertEquals("线路一/3", last().getId());
        addressArrives();
    }

    @Test
    public void aCachedStartWithAWorkingAddressIsNotRestartedByTheFreshDetail() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10));
        addressArrives();
        open(line("线路一", 12));
        assertEquals(1, requests.size());
        assertEquals("the fresh detail's new episodes are merged in", 12, state.getFlags().get(0).getEpisodes().size());
    }

    @Test
    public void aCachedFailureCountsWhenTheSourceHasNothing() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10), line("线路二", 10));
        addressFails();
        Vod empty = new Vod() {
            @Override public String getId() { return ID; }
        };
        controller.onDetailResult(new VodDetailResult(key, ID, Result.vod(empty)));
        assertFalse("the failure is handled as it would have been", errors.isEmpty());
    }

    private void saved(String line, String episode) {
        saved.setVodFlag(line);
        saved.setVodRemarks(episode);
    }

    private VodPlayRequest last() {
        return requests.get(requests.size() - 1);
    }

    /** The address call fails after a while (a timeout): the line is taken for down. */
    private void addressFails() {
        now += VodPlaybackController.QUICK_FAILURE_MS + 1;
        answer(new PlaybackResult<>(last(), null, new java.io.IOException("connection reset")));
    }

    /** The address call comes back at once without an address: a hiccup of the source's own service. */
    private void addressHiccups() {
        now += 200;
        answer(new PlaybackResult<>(last(), null, new java.io.IOException("Player response unavailable")));
    }

    /** As ResourceResponseSchema hands a source's refusal on: its words ride along as the cause. */
    private void sourceSays(String words) {
        answer(new PlaybackResult<>(last(), null, new java.io.IOException("Source response unavailable", new java.io.IOException(words))));
    }

    private String shown() {
        return errors.get(errors.size() - 1);
    }

    private void addressArrives() {
        Result result = new Result();
        result.setUrl("http://127.0.0.1/" + requests.size());
        answer(new PlaybackResult<>(last(), result));
    }

    private void answer(PlaybackResult<VodPlayRequest> result) {
        if (result.request() != calledOff) controller.onPlaybackResult(result);
    }

    @Test
    public void aScannedLineOpensInPlaceOfAnUnscannedSavedDrive() {
        saved("UC", "第5集");
        open(line("UC", 24), line("夸父", 24), line("嘟嘟", 24), line("线路一", 24));
        assertEquals("嘟嘟", last().getFlag());
        assertEquals("嘟嘟/5", last().getId());
    }

    @Test
    public void aSavedLineThatNeedsNoScanStays() {
        saved("线路一", "第5集");
        open(line("嘟嘟", 24), line("线路一", 24));
        assertEquals("线路一", last().getFlag());
    }

    @Test
    public void nothingScannedLeavesTheSourceOrderAndTheSavedLine() {
        DriveLogins.setScanned(family -> false);
        saved("夸父", "第3集");
        open(line("UC", 24), line("夸父", 24));
        assertEquals("夸父", last().getFlag());
        assertEquals("UC", state.getFlags().get(0).getFlag());
    }

    @Test
    public void theLineThatHasTheEpisodeOpensAndAPickedLineGivesTheClosest() {
        // Supersedes 3.1.13 (嘟嘟 第20集 from the start): the user wants 第22集 itself (2026-11-14).
        saved("UC", "第22集");
        saved.setPosition(600_000);
        saved.setDuration(1_200_000);
        open(line("UC", 24), line("嘟嘟", 20));
        assertEquals("UC/22", last().getId());
        assertTrue(searches.isEmpty());
        controller.pickFlag(state.getFlags().get(0));
        assertEquals("嘟嘟/20", last().getId());
        assertEquals(C.TIME_UNSET, saved.getPosition());
    }

    @Test
    public void theSameEpisodeKeepsItsPosition() {
        saved("UC", "第5集");
        saved.setPosition(600_000);
        saved.setDuration(1_200_000);
        open(line("UC", 24), line("嘟嘟", 24));
        assertEquals("嘟嘟/5", last().getId());
        assertEquals(600_000, saved.getPosition());
    }

    @Test
    public void failingLinesGoRoundOnceThenTheNextSource() {
        saved("线路二", "第5集");
        open(line("线路一", 24), line("线路二", 24), line("线路三", 24));
        assertEquals("线路二", last().getFlag());
        addressFails();
        assertEquals("线路三", last().getFlag());
        addressFails();
        assertEquals("线路一", last().getFlag());
        assertTrue(searches.isEmpty());
        addressFails();
        assertEquals(List.of("线路三", "线路一"), switched);
        assertEquals(List.of("QA"), searches);
    }

    @Test
    public void aLineThatPlayedCountsAgainIfItFailsLater() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressFails();
        assertEquals("线路二", last().getFlag());
        addressArrives();
        controller.playbackReady();
        for (int i = 0; i < 2; i++) {
            controller.playbackError("stalled");
            addressArrives();
        }
        controller.playbackError("stalled");
        assertEquals("线路一", last().getFlag());
        assertTrue(searches.isEmpty());
    }

    @Test
    public void pickingAnEpisodeGivesEveryLineItsTurnAgain() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressFails();
        controller.selectEpisode(state.getFlag().getEpisodes().get(7));
        addressFails();
        assertEquals("线路一", last().getFlag());
        assertEquals("线路一/8", last().getId());
        assertTrue(searches.isEmpty());
    }

    @Test
    public void aSourceWhoseLocalServerRefusesIsRetriedOnceBeforeMoving() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressArrives();
        controller.playbackError("refused", true);
        assertEquals(1, retried);
        assertEquals("线路一", last().getFlag());
        addressArrives();
        controller.playbackError("refused", true);
        assertEquals(1, retried);
        assertEquals("线路二", last().getFlag());
    }

    @Test
    public void aStalledPlayerRetriesTheLineTwiceBeforeMoving() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressArrives();
        controller.playbackError("stalled");
        assertEquals(1, retried);
        assertEquals("线路一", last().getFlag());
        addressArrives();
        controller.playbackError("stalled");
        assertEquals(2, retried);
        assertEquals("线路一", last().getFlag());
        addressArrives();
        controller.playbackError("stalled");
        assertEquals(2, retried);
        assertEquals("线路二", last().getFlag());
    }

    @Test
    public void aNewDetailForgetsFailedLines() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressFails();
        assertEquals("线路二", last().getFlag());
        open(line("线路一", 24), line("线路二", 24));
        addressFails();
        assertEquals("线路一", last().getFlag());
        assertTrue(searches.isEmpty());
    }

    @Test
    public void aDriveNotLoggedInIsSaidSoAndItsOtherLinesArePassedOver() {
        DriveLogins.setScanned(family -> false);
        saved("夸克1", "第5集");
        open(line("夸克1", 24), line("夸克2", 24), line("百度1", 24), line("百度2", 24), line("线路一", 24));
        sourceSays("[quark](auth) 还没有配置夸克 Cookie，请先去配置中心登录夸克");
        assertEquals("夸克网盘还没有登录\n源提示：还没有配置夸克 Cookie，请先去配置中心登录夸克\n请在这个片源自己的配置中心登录", shown());
        assertEquals("百度1", last().getFlag());
        assertEquals("the line it goes on to says why, for the notice above is gone at once", List.of("夸克网盘还没有登录"), switchReasons);
        sourceSays("[baidu](auth) 还没有配置百度网盘 Cookie，请先去配置中心登录百度网盘");
        assertEquals("夸克网盘、百度网盘还没有登录\n源提示：还没有配置百度网盘 Cookie，请先去配置中心登录百度网盘\n请在这个片源自己的配置中心登录", shown());
        assertEquals("线路一", last().getFlag());
        assertEquals(3, requests.size());
        addressFails();
        assertEquals("此线路暂时无法连接\n其余线路需要先登录夸克网盘、百度网盘", shown());
        assertEquals(3, requests.size());
        assertEquals(List.of("QA"), searches);
    }

    /** The other lines are of the same drive, and no source has been looked for yet: the reason is said once one is found. */
    @Test
    public void theReasonWaitsForTheSourceThatIsLookedFor() {
        DriveLogins.setScanned(family -> false);
        saved("夸克1", "第5集");
        open(line("夸克1", 24), line("夸克2", 24));
        sourceSays("[quark](auth) 还没有配置夸克 Cookie，请先去配置中心登录夸克");
        assertEquals(List.of("QA"), searches);
        assertTrue(switchReasons.isEmpty());
        otherSource("qb");
        assertEquals(List.of("夸克网盘还没有登录"), switchReasons);
        open(line("线路一", 24));
        addressFails();
        otherSource("qc");
        assertEquals("of that change only", List.of("夸克网盘还没有登录", ""), switchReasons);
    }

    /** The user's drive is full: only said. The lines go round as before, the drive's others too. */
    @Test
    public void aFullDriveIsSaidAndItsOtherLinesAreStillTried() {
        DriveLogins.setScanned(Set.of("quark")::contains);
        saved("夸克1", "第5集");
        open(line("夸克1", 24), line("夸克2", 24), line("线路一", 24));
        sourceSays("夸克盘容量不足,请购买会员扩容或清理空间");
        assertEquals("夸克网盘容量不足，请清理空间或扩容后再试", shown());
        assertEquals("夸克2", last().getFlag());
        assertEquals(List.of("夸克网盘容量不足"), switchReasons);
        addressFails();
        assertEquals("此线路暂时无法连接", shown());
        assertEquals("a failure without words has no reason to tell", "", switchReasons.get(1));
    }

    @Test
    public void aLinePickedByHandIsAskedAndALoginSinceIsNoticed() {
        DriveLogins.setScanned(family -> false);
        saved("夸克1", "第5集");
        open(line("夸克1", 24), line("夸克2", 24), line("夸克3", 24));
        sourceSays("还没有配置夸克 Cookie，请先去配置中心登录夸克");
        assertEquals(1, requests.size());
        assertEquals(List.of("QA"), searches);
        // The user logs in and picks another line of that drive.
        controller.pickFlag(state.getFlags().get(1));
        assertEquals("夸克2", last().getFlag());
        addressArrives();
        controller.playbackReady();
        // Later that line breaks for another reason: it is retried in place, and it is the line that stays.
        for (int i = 0; i < 2; i++) {
            controller.playbackError("stalled");
            addressArrives();
        }
        int asked = requests.size();
        controller.playbackError("stalled");
        assertEquals(asked, requests.size());
        assertEquals("夸克2", state.getFlag().getFlag());
        assertEquals("stalled" + VodPlaybackController.PICKED_LINE_HINT, shown());
    }

    @Test
    public void aLinePickedByHandStaysWhenItsAddressFails() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24), line("线路三", 24));
        addressArrives();
        controller.playbackReady();
        controller.pickFlag(state.getFlags().get(1));
        assertEquals("线路二/5", last().getId());
        int asked = requests.size();
        addressFails();
        assertEquals("no other line is asked", asked, requests.size());
        assertEquals("线路二", state.getFlag().getFlag());
        assertTrue(switched.isEmpty());
        assertTrue(searches.isEmpty());
        assertEquals("此线路暂时无法连接" + VodPlaybackController.PICKED_LINE_HINT, shown());
        // Picking it again asks it again, once.
        controller.pickFlag(state.getFlags().get(1));
        assertEquals(asked + 1, requests.size());
        assertEquals("线路二/5", last().getId());
        controller.pickFlag(state.getFlags().get(1));
        assertEquals("not while that answer is awaited", asked + 1, requests.size());
    }

    @Test
    public void theNextEpisodeStaysOnThePickedLineToo() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        controller.pickFlag(state.getFlags().get(1));
        addressArrives();
        controller.playbackReady();
        controller.nextEpisode(false);
        assertEquals("线路二/6", last().getId());
        int asked = requests.size();
        addressFails();
        assertEquals(asked, requests.size());
        assertEquals("线路二", state.getFlag().getFlag());
        assertTrue(searches.isEmpty());
    }

    @Test
    public void aLineTheAppChoseStillHandsOverAfterAnotherWasPicked() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24), line("线路三", 24));
        // Picked, then the user changes source by hand: the pick belonged to the lines of the other source.
        controller.pickFlag(state.getFlags().get(1));
        Vod other = new Vod() {
            @Override public String getName() { return "QA"; }
            @Override public String getId() { return ID; }
        };
        other.setSite(Site.get("other", "OTHER"));
        controller.selectSource(other);
        open(line("线路一", 24), line("线路二", 24));
        String opened = last().getFlag();
        addressFails();
        org.junit.Assert.assertNotEquals("the other line of the new source is asked", opened, last().getFlag());
        assertEquals(1, switched.size());
    }

    @Test
    public void theSourcesFreshAddressesReplaceTheKeptOnesInsteadOfDoublingTheList() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10), line("线路二", 10));
        VodPlayRequest kept = last();
        assertEquals("线路一/3", kept.getId());
        // The source answers with the same episodes under new addresses, as a drive source does.
        open(fresh("线路一", 12), fresh("线路二", 10));
        Flag first = state.getFlags().get(0);
        assertEquals("the list is the source's, not both", 12, first.getEpisodes().size());
        assertEquals("新/线路一/3", first.getEpisodes().get(2).getUrl());
        assertEquals(2, first.getPosition());
        assertTrue(first.getEpisodes().get(2).isSelected());
        // The address asked with the kept one still belongs to that episode.
        Result result = new Result();
        result.setUrl("http://127.0.0.1/kept");
        controller.onPlaybackResult(new PlaybackResult<>(kept, result));
        assertEquals(kept, state.getPlayingRequest());
        assertEquals(1, requests.size());
    }

    @Test
    public void aKeptAddressThatFailedIsAskedAgainWithTheFreshOne() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10), line("线路二", 10));
        addressFails();
        open(fresh("线路一", 10), fresh("线路二", 10));
        assertEquals(2, requests.size());
        assertEquals("新/线路一/3", last().getId());
        // Should that fail as well, the next line is asked with its fresh address too.
        addressFails();
        assertEquals("新/线路二/3", last().getId());
    }

    @Test
    public void aLineTheSourceNoLongerListsGoesUnlessItIsPlaying() {
        saved("线路二", "第3集");
        openCached(line("线路一", 10), line("线路二", 10), line("线路三", 10));
        addressArrives();
        open(fresh("线路四", 10), fresh("线路三", 10));
        List<String> names = new ArrayList<>();
        for (Flag flag : state.getFlags()) names.add(flag.getFlag());
        assertEquals(List.of("线路四", "线路二", "线路三"), names);
        assertEquals("线路二", state.getFlag().getFlag());
        assertEquals("nothing is asked again", 1, requests.size());
    }

    @Test
    public void anOldDetailIsAskedAgainBeforeAFailureCountsAgainstTheLine() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressArrives();
        controller.playbackReady();
        // Hours later, the TV back from standby, the next episode's address no longer works.
        now += 6 * 60 * 60_000L;
        controller.nextEpisode(false);
        assertEquals("线路一/6", last().getId());
        addressArrives();
        int asked = requests.size();
        controller.playbackError("HTTP 404");
        assertEquals("the source is asked for its detail, not the line twice more", 1, freshDetails);
        assertEquals(asked, requests.size());
        assertEquals(0, retried);
        assertTrue(errors.isEmpty());
        open(fresh("线路一", 24), fresh("线路二", 24));
        assertEquals("新/线路一/6", last().getId());
        assertEquals("线路一", state.getFlag().getFlag());
        // The fresh address failing is an ordinary failure: retried in place, then the next line.
        addressArrives();
        controller.playbackError("HTTP 404");
        addressArrives();
        controller.playbackError("HTTP 404");
        addressArrives();
        controller.playbackError("HTTP 404");
        assertEquals(1, freshDetails);
        assertEquals("新/线路二/6", last().getId());
    }

    @Test
    public void aRecentDetailIsNotAskedAgain() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        now += 10 * 60_000L;
        addressFails();
        assertEquals(0, freshDetails);
        assertEquals("线路二", last().getFlag());
    }

    @Test
    public void anOldDetailThatCannotBeHadLetsTheFailureCount() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        now += 2 * 60 * 60_000L;
        addressFails();
        assertEquals(1, freshDetails);
        assertEquals(1, requests.size());
        Vod empty = new Vod() {
            @Override public String getId() { return ID; }
        };
        controller.onDetailResult(new VodDetailResult(key, ID, Result.vod(empty)));
        assertEquals("线路二", last().getFlag());
        assertEquals(1, freshDetails);
    }

    @Test
    public void aSourceTriedInsteadStartsOnALineWhoseDriveWasNotRefused() {
        DriveLogins.setScanned(family -> false);
        saved("夸克1", "第5集");
        open(line("夸克1", 24), line("夸克2", 24));
        sourceSays("还没有配置夸克 Cookie，请先去配置中心登录夸克");
        assertEquals(List.of("QA"), searches);
        int asked = requests.size();
        state.setAutoFallback(true);
        open(line("夸克原画", 24), line("线路一", 24));
        assertEquals(asked + 1, requests.size());
        assertEquals("线路一", last().getFlag());
    }

    @Test
    public void aLineTheUserPicksCancelsTheChangeOfSource() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressFails();
        addressFails();
        assertEquals(List.of("QA"), searches);
        assertTrue(state.isSelectFirstSource());
        controller.pickFlag(state.getFlags().get(0));
        org.junit.Assert.assertFalse(state.isSelectFirstSource());
        assertEquals("线路一", last().getFlag());
    }

    @Test
    public void theNextSourceOpensOnTheEpisodeBeingWatchedNotTheFirst() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 24));
        assertEquals("线路一/20", last().getId());
        addressFails();
        assertEquals(List.of("QA"), searches);
        otherSource("qb");
        assertEquals("qb", key);
        // The other source was seen before at 第1集: what is watched now wins.
        open(line("线路A", 30), line("线路B", 30));
        assertEquals("线路A/20", last().getId());
        History moved = stored.get("qb@@@1@@@0");
        assertEquals("第20集", moved.getVodRemarks());
        assertEquals(600_000, moved.getPosition());
    }

    @Test
    public void aLineWithoutTheEpisodeIsPassedOverForAnotherSource() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 24), line("线路二", 12), line("线路三", 24));
        addressFails();
        assertEquals("线路三/20", last().getId());
        addressFails();
        // 线路二 stops at 第12集: no line left has 第20集, so the search for another source starts.
        assertEquals(2, requests.size());
        assertEquals(List.of("QA"), searches);
    }

    @Test
    public void openedForAnEpisodeThisSourceLacksLooksElsewhere() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 12), line("线路二", 12));
        assertTrue(requests.isEmpty());
        assertEquals("本片源没有第20集，正在查找其他片源", shown());
        assertEquals(List.of("QA"), searches);
        otherSource("qb");
        open(line("线路A", 24));
        assertEquals("线路A/20", last().getId());
    }

    @Test
    public void whenNoOtherSourceAnswersTheClosestEpisodeHerePlays() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 12), line("线路二", 12));
        assertTrue(requests.isEmpty());
        // Every source has answered and none has the title.
        controller.onSearchFinished();
        assertEquals("线路一/12", last().getId());
        assertEquals(List.of("其他片源也没有第20集，改为播放第12集"), notices);
        // Another episode: the time saved for 第20集 does not apply.
        assertEquals("第12集", saved.getVodRemarks());
        assertEquals(C.TIME_UNSET, saved.getPosition());
        // Once: a later end of search does nothing more.
        controller.onSearchFinished();
        assertEquals(1, requests.size());
    }

    @Test
    public void whenOtherSourcesLackItTooPlaybackReturnsToTheFirstSource() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 12), line("线路二", 12));
        otherSource("qb");
        assertEquals("qb", key);
        open(line("线路A", 10));
        // qb stops at 第10集 and the search is still running: wait.
        assertTrue(requests.isEmpty());
        controller.onSearchFinished();
        assertEquals(KEY, key);
        assertTrue(requests.isEmpty());
        open(line("线路一", 12), line("线路二", 12));
        assertEquals("线路一/12", last().getId());
        assertEquals(List.of("其他片源也没有第20集，改为播放第12集"), notices);
        assertEquals("线路一", saved.getVodFlag());
        assertEquals(List.of("QA"), searches);
    }

    @Test
    public void theFirstSourcesHistoryMergedAwayStillReturnsToTheClosestEpisode() {
        saved("线路二", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 12), line("线路二", 12));
        otherSource("qb");
        open(line("线路A", 10));
        mergedAway = true;
        controller.onSearchFinished();
        assertEquals(KEY, key);
        open(line("线路一", 12), line("线路二", 12));
        // Not 线路一/1, where a new row would start: the line and the closest episode of what was wanted.
        assertEquals("线路二/12", last().getId());
        History again = stored.get(saved.getKey());
        assertEquals("第12集", again.getVodRemarks());
        assertEquals(C.TIME_UNSET, again.getPosition());
    }

    @Test
    public void theLastSourceLackingItAfterTheSearchEndedReturnsToo() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 12));
        otherSource("qb");
        // The search ends while qb's detail is on its way.
        controller.onSearchFinished();
        assertEquals("qb", key);
        open(line("线路A", 10));
        assertEquals(KEY, key);
        // Nothing is said yet: qb's lines are still the ones on screen.
        assertTrue(notices.isEmpty());
        open(line("线路一", 12));
        assertEquals("线路一/12", last().getId());
        assertEquals(List.of("其他片源也没有第20集，改为播放第12集"), notices);
        // It fails as well: nothing left, and no going round again.
        addressFails();
        addressFails();
        addressFails();
        int asked = requests.size();
        controller.onSearchFinished();
        assertEquals(asked, requests.size());
        assertEquals(List.of("QA"), searches);
    }

    @Test
    public void anotherSourceWithTheEpisodeEndsTheMatter() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 12));
        otherSource("qb");
        open(line("线路A", 24));
        assertEquals("线路A/20", last().getId());
        addressArrives();
        controller.playbackReady();
        controller.onSearchFinished();
        assertEquals("qb", key);
        assertEquals(1, requests.size());
        assertTrue(notices.isEmpty());
    }

    @Test
    public void aPickByHandWhileSearchingIsLeftAlone() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        Flag first = line("线路一", 12);
        open(first);
        controller.selectEpisode(first.getEpisodes().get(2));
        assertEquals("线路一/3", last().getId());
        controller.onSearchFinished();
        assertEquals(1, requests.size());
        assertTrue(notices.isEmpty());
    }

    /** 第20集 is looked for in other sources; the user takes 第4集 here, and it plays while qb is found and only listed. */
    private void anotherEpisodeIsPickedDuringTheSearch() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        Flag first = line("线路一", 12);
        open(first);
        controller.selectEpisode(first.getEpisodes().get(3));
        assertEquals("线路一/4", last().getId());
        addressArrives();
        controller.playbackReady();
        otherSource("qb");
        assertEquals("what was picked plays", KEY, key);
    }

    @Test
    public void theNextSourceOpensOnTheEpisodePickedDuringTheSearch() {
        anotherEpisodeIsPickedDuringTheSearch();
        playerFails("connection reset");
        assertEquals("qb", key);
        open(line("线路A", 24));
        assertEquals("线路A/4", last().getId());
    }

    @Test
    public void aSourcePickedByHandOpensOnTheEpisodePickedDuringTheSearch() {
        anotherEpisodeIsPickedDuringTheSearch();
        saved.setPosition(90_000);
        saved.setDuration(1_200_000);
        pickSource("qc");
        open(line("线路C", 24));
        assertEquals("线路C/4", last().getId());
        assertEquals("where that one was", 90_000, stored.get("qc@@@1@@@0").getPosition());
    }

    /** Playback has moved on to 第5集 by itself. */
    @Test
    public void theNextSourceOpensOnTheEpisodePlaybackHasMovedOnTo() {
        anotherEpisodeIsPickedDuringTheSearch();
        controller.playbackEnded();
        assertEquals("线路一/5", last().getId());
        addressArrives();
        controller.playbackReady();
        playerFails("connection reset");
        assertEquals("qb", key);
        open(line("线路A", 24));
        assertEquals("线路A/5", last().getId());
    }

    /** 第20集 is looked for in other sources and the line in hand is pressed: nothing played, and what was found was only listed. */
    @Test
    public void theLineInHandPickedDuringTheSearchPlaysItsClosestEpisode() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 12), line("线路二", 12));
        assertTrue(requests.isEmpty());
        controller.pickFlag(state.getFlag());
        assertEquals("as any other line picked", 1, requests.size());
        assertEquals("线路一/12", last().getId());
        assertEquals("the time saved is that of 第20集", C.TIME_UNSET, saved.getPosition());
        // The line the user picked stays, and pressed once more it is not begun anew.
        otherSource("qb");
        assertEquals(KEY, key);
        controller.pickFlag(state.getFlag());
        assertEquals(1, requests.size());
        addressFails();
        assertEquals("此线路暂时无法连接" + VodPlaybackController.PICKED_LINE_HINT, shown());
        assertEquals("线路一", state.getFlag().getFlag());
    }

    /** 第20集 is wanted at half its time, which the source has by now; the copy of its detail is from before. */
    private void wanted() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
    }

    private void openFailing() {
        controller.onDetailResult(new VodDetailResult(key, ID, Result.error("暂时无法连接此资源，请稍后再试")));
    }

    @Test
    public void aSourceTheAppGoesOverToIsAskedItselfWhenItsKeptCopyLacksTheEpisode() {
        wanted();
        open(line("线路一", 12));
        otherSource("qb");
        openCached(line("线路A", 18));
        assertEquals("not passed over on the word of the copy", 1, errors.size());
        assertEquals(1, freshDetails);
        assertTrue(requests.isEmpty());
        open(line("线路A", 24));
        assertEquals("qb", key);
        assertEquals("线路A/20", last().getId());
        assertEquals(1, errors.size());
    }

    @Test
    public void aSourcePickedByHandOpensOnTheEpisodeItsKeptCopyLacks() {
        wanted();
        open(line("线路一", 24));
        addressArrives();
        controller.playbackReady();
        pickSource("qb");
        openCached(line("线路A", 18));
        assertEquals("第18集 of the copy is not played meanwhile", 1, requests.size());
        assertEquals(1, freshDetails);
        open(line("线路A", 24));
        assertEquals("线路A/20", last().getId());
    }

    /** Its progress came from another device, say. */
    @Test
    public void aTitleOpenedForAnEpisodeItsKeptCopyLacksWaitsForTheSource() {
        wanted();
        openCached(line("线路一", 12), line("线路二", 18));
        assertEquals(1, freshDetails);
        assertTrue(requests.isEmpty());
        assertTrue("nothing is looked for elsewhere", errors.isEmpty() && searches.isEmpty());
        open(line("线路一", 24), line("线路二", 24));
        assertEquals("线路一/20", last().getId());
        assertEquals(600_000, saved.getPosition());
        assertEquals("once", 1, freshDetails);
    }

    @Test
    public void aKeptCopyWithTheEpisodeOnOneOfItsLinesIsPlayedFromAtOnce() {
        wanted();
        openCached(line("线路一", 12), line("线路二", 24));
        assertEquals("线路二/20", last().getId());
        assertEquals(0, freshDetails);
    }

    /** 第20集 was watched on qb since, whose row is the title's only one: it opened on 第1集 of the copy. */
    @Test
    public void aTitleWatchedFurtherOnAnotherSourceIsNotOpenedOnTheKeptCopy() {
        History elsewhere = new History();
        elsewhere.setKey("qb@@@" + ID + "@@@0");
        elsewhere.setVodRemarks("第20集");
        stored.put(elsewhere.getKey(), elsewhere);
        mergedAway = true;
        openCached(line("线路一", 18));
        assertTrue(requests.isEmpty());
        assertEquals(1, freshDetails);
    }

    @Test
    public void theSourceItselfLackingTheEpisodeIsTakenAtItsWord() {
        wanted();
        openCached(line("线路一", 12));
        open(line("线路一", 12));
        assertEquals("本片源没有第20集，正在查找其他片源", shown());
        assertEquals(List.of("QA"), searches);
        assertEquals(1, freshDetails);
    }

    /** The page closed with the source's error, where the copy still leads to another source. */
    @Test
    public void withNothingFromTheSourceTheKeptCopyIsWhatThereIs() {
        wanted();
        openCached(line("线路一", 12));
        openFailing();
        assertEquals(0, finished);
        assertEquals("本片源没有第20集，正在查找其他片源", shown());
        otherSource("qb");
        open(line("线路A", 24));
        assertEquals("线路A/20", last().getId());
    }

    @Test
    public void theCopyPutAsideIsForgottenWithItsSource() {
        wanted();
        open(line("线路一", 12));
        otherSource("qb");
        openCached(line("线路A", 18));
        pickSource("qc");
        openFailing();
        assertEquals("the page the title was watched on stays", 0, finished);
        assertTrue("qb's copy is no word of qc", requests.isEmpty());
    }

    /** The first source has said itself that it lacks the episode: back there the copy, of just now, plays at once. */
    @Test
    public void onTheWayBackTheKeptCopyIsGoodEnough() {
        onTheWayBack();
        openCached(line("线路一", 12));
        assertEquals("线路一/12", last().getId());
        assertEquals(List.of("其他片源也没有第20集，改为播放第12集"), notices);
        assertEquals(0, freshDetails);
    }

    /** Nobody has 第20集: the first source is asked for its detail again, to play the closest one. */
    private void onTheWayBack() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 12));
        otherSource("qb");
        open(line("线路A", 10));
        controller.onSearchFinished();
        assertEquals(KEY, key);
        assertTrue(requests.isEmpty());
    }

    @Test
    public void aSourcePickedOnTheWayBackIsNotSaidToLackTheEpisode() {
        onTheWayBack();
        pickSource("qc");
        open(line("线路C", 24));
        assertEquals("线路C/20", last().getId());
        assertEquals("it said 其他片源也没有第20集，改为播放第20集", List.of(), notices);
    }

    /** 换源 on the way back: the source found has it as well. */
    @Test
    public void aSourceLookedForAnewOnTheWayBackIsNotSaidToLackTheEpisode() {
        onTheWayBack();
        controller.manualSwitchSource();
        assertEquals(2, searches.size());
        otherSource("qc");
        assertEquals("qc", key);
        open(line("线路C", 24));
        assertEquals("线路C/20", last().getId());
        assertEquals(List.of(), notices);
    }

    @Test
    public void linesThatAllFailStillEndWhereTheyDid() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressFails();
        addressFails();
        addressFails();
        assertEquals(List.of("QA"), searches);
        int asked = requests.size();
        controller.onSearchFinished();
        assertEquals(asked, requests.size());
        assertTrue(notices.isEmpty());
    }

    @Test
    public void aSourceThePickedByHandIsPlayedAsItIs() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 24));
        Vod vod = new Vod() {
            @Override public String getName() { return "QA"; }
            @Override public String getId() { return ID; }
        };
        vod.setSite(Site.get("qc", "QC"));
        controller.selectSource(vod);
        open(line("线路C", 12));
        assertEquals("线路C/12", last().getId());
        assertTrue(searches.isEmpty());
    }

    @Test
    public void theCreditsAskForTheNextEpisodeOnlyOnce() {
        saved("线路一", "第1集");
        open(line("线路一", 3));
        addressArrives();
        saved.setLineSkip(C.TIME_UNSET, 60_000);
        // The old episode keeps ticking until the next one's address arrives: it must not skip 第2集.
        for (int second = 0; second < 5; second++) controller.onTimeChanged(now + second * 1000L, 1_150_000 + second * 1000L, 1_200_000);
        assertEquals(2, requests.size());
        assertEquals("线路一/2", last().getId());
        addressArrives();
        // The last episode's credits: once, then quiet however long the TV is left on it.
        for (int second = 0; second < 5; second++) controller.onTimeChanged(now + second * 1000L, 1_150_000 + second * 1000L, 1_200_000);
        assertEquals("线路一/3", last().getId());
        addressArrives();
        int asked = requests.size();
        for (int second = 0; second < 5; second++) controller.onTimeChanged(now + second * 1000L, 1_150_000 + second * 1000L, 1_200_000);
        assertEquals(asked, requests.size());
    }

    @Test
    public void aFailureBeforeTheEpisodeEverPlayedRetriesQuietlyOnce() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressArrives();
        // The first address fails at once; nothing had played yet.
        controller.playbackError("HTTP 500");
        assertEquals(1, retried);
        assertEquals(1, quietRetries);
        addressArrives();
        // It fails again: the log says so without "quiet". No retry has a notice (user 2026-12-23).
        controller.playbackError("HTTP 500");
        assertEquals(2, retried);
        assertEquals(1, quietRetries);
    }

    @Test
    public void aStallAfterPlayingIsNotAQuietRetry() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressArrives();
        controller.playbackReady();
        controller.playbackError("stalled");
        assertEquals(1, retried);
        assertEquals(0, quietRetries);
    }

    @Test
    public void anOrdinaryFailureSaysNothingAboutLogins() {
        saved("夸克1", "第5集");
        open(line("夸克1", 24), line("夸克2", 24));
        addressFails();
        assertEquals("此线路暂时无法连接", shown());
        assertEquals("夸克2", last().getFlag());
    }

    @Test
    public void nextSkipsASecondCopyOfTheSameEpisode() {
        saved("线路一", "22.mp4");
        open(named("线路一", "21.mp4", "22.mp4", "22.mp4", "23.mp4"));
        assertEquals("线路一/1", last().getId());
        addressArrives();
        controller.nextEpisode(true);
        assertEquals("线路一/3", last().getId());
    }

    @Test
    public void previousSkipsItToo() {
        saved("线路一", "23.mp4");
        open(named("线路一", "21.mp4", "21.mp4", "22.mp4", "22.mp4", "23.mp4"));
        addressArrives();
        controller.prevEpisode(true);
        assertEquals("线路一/3", last().getId());
        addressArrives();
        controller.prevEpisode(true);
        assertEquals("线路一/1", last().getId());
    }

    @Test
    public void aLineOfOneNameStillSteps() {
        saved("线路一", "正片");
        open(named("线路一", "正片", "正片", "正片"));
        addressArrives();
        controller.nextEpisode(true);
        assertEquals("线路一/1", last().getId());
    }

    @Test
    public void aQuickAddressFailureIsAskedOnceMoreBeforeTheLineIsLeft() {
        // A Xiaomi TV, 2026-11-23: one answer without an address after 0.2s and the fast line was left for a slow one.
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        int asked = requests.size();
        addressHiccups();
        assertEquals("the same line is asked again", asked + 1, requests.size());
        assertEquals("线路一/5", last().getId());
        assertTrue(switched.isEmpty());
        assertTrue("nothing is said yet", errors.isEmpty());
        addressArrives();
        controller.playbackReady();
        assertEquals("线路一", state.getFlag().getFlag());
        assertEquals(null, policy.getSavedLine());
    }

    @Test
    public void aLineLeftAfterAHiccupIsAskedAgainForTheNextEpisode() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressHiccups();
        addressHiccups();
        assertEquals("线路二/5", last().getId());
        assertEquals(List.of("线路二"), switched);
        // The line that was left stays the saved one: the title opens on it again, from the history too.
        assertEquals("线路一", policy.getSavedLine());
        addressArrives();
        controller.playbackReady();
        controller.nextEpisode(false);
        assertEquals("线路一/6", last().getId());
        assertEquals("线路一", state.getFlag().getFlag());
        assertEquals(null, policy.getSavedLine());
        addressArrives();
        controller.playbackReady();
        controller.nextEpisode(false);
        assertEquals("线路一/7", last().getId());
    }

    @Test
    public void aLineLeftTwoEpisodesInARowIsLeftForGood() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressHiccups();
        addressHiccups();
        addressArrives();
        controller.playbackReady();
        controller.nextEpisode(false);
        assertEquals("线路一/6", last().getId());
        addressHiccups();
        addressHiccups();
        assertEquals("线路二/6", last().getId());
        assertEquals("the line moved to is the saved one now", null, policy.getSavedLine());
        addressArrives();
        controller.playbackReady();
        controller.nextEpisode(false);
        assertEquals("线路二/7", last().getId());
    }

    @Test
    public void aLineThatPlaysAgainForgetsThatItWasLeft() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressHiccups();
        addressHiccups();
        addressArrives();
        controller.playbackReady();
        controller.nextEpisode(false);
        addressArrives();
        controller.playbackReady();
        assertEquals("线路一", state.getFlag().getFlag());
        // Much later it hiccups again: left for that episode only, as the first time.
        controller.nextEpisode(false);
        addressHiccups();
        addressHiccups();
        assertEquals("线路二/7", last().getId());
        assertEquals("线路一", policy.getSavedLine());
        addressArrives();
        controller.playbackReady();
        controller.nextEpisode(false);
        assertEquals("线路一/8", last().getId());
    }

    @Test
    public void aLineThatTookItsTimeToFailIsLeftForGoodAsBefore() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        int asked = requests.size();
        addressFails();
        assertEquals("not asked again: it would cost as long once more", asked + 1, requests.size());
        assertEquals("线路二/5", last().getId());
        assertEquals(null, policy.getSavedLine());
        addressArrives();
        controller.playbackReady();
        controller.nextEpisode(false);
        assertEquals("线路二/6", last().getId());
    }

    @Test
    public void aRefusalInTheSourcesOwnWordsIsNotAskedAgain() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        int asked = requests.size();
        sourceSays("视频损坏 请尝试更换下一条线路");
        assertEquals(asked + 1, requests.size());
        assertEquals("线路二/5", last().getId());
        assertEquals(null, policy.getSavedLine());
    }

    @Test
    public void pickingALineByHandEndsTheReturn() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24), line("线路三", 24));
        addressHiccups();
        addressHiccups();
        assertEquals("线路一", policy.getSavedLine());
        addressArrives();
        controller.playbackReady();
        controller.pickFlag(state.getFlags().get(2));
        assertEquals(null, policy.getSavedLine());
        addressArrives();
        controller.playbackReady();
        controller.nextEpisode(false);
        assertEquals("线路三/6", last().getId());
    }

    @Test
    public void theSavedLineIsWrittenInPlaceOfTheOnePassedThrough() {
        History playing = new History();
        playing.setVodFlag("线路二");
        VodHistoryPolicy written = new VodHistoryPolicy();
        assertEquals("线路二", written.forSave(playing).getVodFlag());
        written.setSavedLine("线路一");
        assertEquals("线路一", written.forSave(playing).getVodFlag());
    }

    /** The player gives up on the episode in hand: both retries in place, then the failure shows. */
    private void playerFails(String msg) {
        for (int i = 0; i < 2; i++) {
            controller.playbackError(msg);
            addressArrives();
        }
        controller.playbackError(msg);
    }

    @Test
    public void theEpisodePressedAfterItsAddressFailedIsAskedOnceMore() {
        saved("线路一", "第5集");
        saved.setPosition(600_000);
        saved.setDuration(1_200_000);
        open(line("线路一", 24));
        addressFails();
        int asked = requests.size();
        assertTrue(controller.retryShownFailure());
        assertEquals(asked + 1, requests.size());
        assertEquals("线路一/5", last().getId());
        assertEquals("where it was", 600_000, saved.getPosition());
        assertFalse("not while that answer is awaited", controller.retryShownFailure());
        assertEquals(asked + 1, requests.size());
    }

    @Test
    public void theEpisodePressedAfterThePlayerGaveUpIsAskedOnceMoreAndNoOtherSourceIsTaken() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        controller.playbackReady();
        playerFails("stalled");
        assertEquals(List.of("QA"), searches);
        int asked = requests.size();
        assertTrue(controller.retryShownFailure());
        assertEquals(asked + 1, requests.size());
        assertEquals("线路一/5", last().getId());
        addressArrives();
        int told = errors.size();
        controller.playbackError("stalled");
        assertEquals("both retries are spent: shown at once", 2, retried);
        assertEquals(told + 1, errors.size());
        assertEquals(asked + 1, requests.size());
        assertEquals("no second search", List.of("QA"), searches);
        assertEquals(KEY, key);
        assertTrue("and it can be pressed again", controller.retryShownFailure());
    }

    @Test
    public void thatPressPicksTheLineAndSourcesFoundMeanwhileAreOnlyListed() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressFails();
        assertTrue("the first source found is waited for", state.isSelectFirstSource());
        assertTrue(controller.retryShownFailure());
        assertFalse(state.isSelectFirstSource());
        otherSource("qb");
        controller.onSearchFinished();
        assertEquals(KEY, key);
        assertEquals(1, state.getSources().size());
        // Failing once more it stays, with a source to go to in hand.
        addressFails();
        assertEquals(KEY, key);
        assertEquals(1, state.getSources().size());
        assertEquals(List.of("QA"), searches);
    }

    /** The font size was changed: the page before has taken the answers from the queue, the new one draws what is kept. */
    @Test
    public void aPageMadeAnewDrawsTheSourcesAlreadyFoundOnce() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        controller.search("QA");
        otherSource("qb");
        otherSource("qc");
        assertEquals(List.of(1, 2), drawnSources);
        drawnSources.clear();
        makePage();
        assertTrue("not before its views and the player are there", drawnSources.isEmpty());
        controller.onPlaybackServiceReady();
        assertEquals(List.of(2), drawnSources);
        otherSource("qd");
        assertEquals("what comes from now on is added to them", List.of(2, 3), drawnSources);
    }

    /** A phone put another configuration in place while the found sources were on screen: a key of theirs can be another source now. */
    @Test
    public void sourcesOfAnotherConfigurationAreNeitherDrawnNorOpened() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        controller.search("QA");
        otherSource("qb");
        assertEquals(List.of(1), drawnSources);
        configReplaced();
        otherSource("qc");
        assertEquals("a batch from before is not added", List.of(1), drawnSources);
        int asked = requests.size();
        Vod vod = new Vod() {
            @Override public String getName() { return "QA"; }
            @Override public String getId() { return ID; }
        };
        vod.setSite(Site.get("qb", "QB"));
        controller.selectSource(vod);
        assertEquals(KEY, key);
        assertEquals(asked, requests.size());
        assertEquals("they leave the page", List.of(1, 0), drawnSources);
        assertEquals(List.of("站源已变更，请重新选择"), notices);
    }

    @Test
    public void aPageWithoutOtherSourcesDrawsNone() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        controller.onPlaybackServiceReady();
        assertTrue(drawnSources.isEmpty());
    }

    @Test
    public void onceAnotherSourceIsTakenThePressDoesNothing() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressFails();
        otherSource("qb");
        assertEquals("qb", key);
        int asked = requests.size();
        assertFalse("its detail is awaited", controller.retryShownFailure());
        assertEquals(asked, requests.size());
        // Nor was a line picked: one of the same name in the new source hands over as before.
        open(line("线路一", 24), line("线路二", 24));
        assertEquals("线路一", last().getFlag());
        addressFails();
        assertEquals("线路二", last().getFlag());
    }

    @Test
    public void aRetryOfTheAppsOwnIsNotStartedASecondTimeByAPress() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressHiccups();
        int asked = requests.size();
        assertFalse("asked once more in place already", controller.retryShownFailure());
        addressArrives();
        controller.playbackReady();
        controller.playbackError("stalled");
        assertEquals(1, retried);
        assertFalse(controller.retryShownFailure());
        assertEquals(asked + 1, requests.size());
    }

    @Test
    public void anEpisodeAskedAgainByOtherMeansIsNotAskedTwiceByAPress() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressFails();
        // The failure shows, and the player's controls (刷新) ask the same episode again: a request just like the
        // one that failed, but not that one.
        controller.refresh();
        int asked = requests.size();
        assertEquals("线路一/5", last().getId());
        assertFalse(controller.retryShownFailure());
        assertEquals(asked, requests.size());
    }

    @Test
    public void aFailureThatWaitsForTheSourcesDetailIsNotAskedByAPress() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10));
        addressFails();
        assertFalse(controller.retryShownFailure());
        assertEquals(1, requests.size());
        open(fresh("线路一", 10));
        assertEquals("新/线路一/3", last().getId());
        // It fails too and is shown. Hours later the same address is started once more (OK in full screen) and
        // fails: the old detail is asked again first, and what was shown before no longer counts.
        addressArrives();
        playerFails("HTTP 404");
        now += 2 * 60 * 60_000L;
        int asked = requests.size();
        controller.playbackError("HTTP 404");
        assertEquals(1, freshDetails);
        assertFalse(controller.retryShownFailure());
        assertEquals(asked, requests.size());
    }

    @Test
    public void aFailureThatWaitsForTheSourcesDetailDoesNotReachTheEpisodePickedSince() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10));
        addressFails();
        controller.selectEpisode(state.getFlag().getEpisodes().get(5));
        assertEquals("线路一/6", last().getId());
        addressArrives();
        int asked = requests.size();
        // The third episode's failure waited for this. The sixth plays: it was stopped and asked once more for it.
        open(fresh("线路一", 10));
        assertEquals(asked, requests.size());
        assertEquals("第6集", state.getEpisode().getName());
        assertTrue(errors.isEmpty());
    }

    @Test
    public void aPlayersFailureThatWaitsDoesNotReachTheEpisodePickedSinceEither() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10));
        addressArrives();
        controller.playbackError("HTTP 404");
        controller.selectEpisode(state.getFlag().getEpisodes().get(5));
        int asked = requests.size();
        // Its address is still awaited when the detail arrives.
        open(fresh("线路一", 10));
        assertEquals(asked, requests.size());
        addressArrives();
        assertEquals("第6集", state.getEpisode().getName());
        assertTrue(errors.isEmpty());
    }

    /** OK in full screen starts the same address once more while the player's failure waits for the source's detail. */
    @Test
    public void aPlayersFailureThatWaitsIsForgottenWhenTheSameAddressPlaysAfterAll() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10), line("线路二", 10));
        addressArrives();
        int shown = spinners;
        controller.playbackError("HTTP 404");
        assertEquals("the wait is to be seen", shown + 1, spinners);
        assertTrue(controller.isAddressAwaited());
        controller.playbackReady();
        assertFalse(controller.isAddressAwaited());
        int asked = requests.size();
        open(fresh("线路一", 10), fresh("线路二", 10));
        assertEquals("the film that plays is not stopped for it", asked, requests.size());
        assertTrue(errors.isEmpty());
    }

    @Test
    public void aPressAsksNothingWhenNothingFailed() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        assertFalse(controller.retryShownFailure());
        addressArrives();
        assertFalse(controller.retryShownFailure());
        controller.playbackReady();
        assertFalse(controller.retryShownFailure());
        // The failure was shown, then the same address started once more after all (OK in full screen) and plays.
        playerFails("stalled");
        controller.playbackReady();
        int asked = requests.size();
        assertFalse(controller.retryShownFailure());
        assertEquals(asked, requests.size());
    }

    @Test
    public void aSourceThatCannotBeChangedCanBeAskedAgainToo() {
        changeable = false;
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressFails();
        assertTrue(searches.isEmpty());
        assertEquals("此线路暂时无法连接" + VodPlaybackController.ONLY_LINE_HINT, shown());
        assertTrue(controller.retryShownFailure());
        assertEquals(2, requests.size());
    }

    @Test
    public void withSeveralLinesThePressAsksTheLineInHandAndStaysOnIt() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressFails();
        assertEquals("线路二/5", last().getId());
        assertFalse("the next line is asked already", controller.retryShownFailure());
        addressFails();
        assertEquals("not picked: the text as it was", "此线路暂时无法连接", shown());
        int asked = requests.size();
        assertTrue(controller.retryShownFailure());
        assertEquals(asked + 1, requests.size());
        assertEquals("线路二/5", last().getId());
        addressFails();
        assertEquals("线路二", state.getFlag().getFlag());
        assertEquals("此线路暂时无法连接" + VodPlaybackController.PICKED_LINE_HINT, shown());
        // As picking the line again does.
        assertTrue(controller.retryShownFailure());
        assertEquals(asked + 2, requests.size());
    }

    @Test
    public void anotherEpisodeOrLineForgetsTheFailure() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressFails();
        addressFails();
        controller.selectEpisode(state.getFlag().getEpisodes().get(7));
        assertFalse(controller.retryShownFailure());
        addressFails();
        addressFails();
        assertEquals("线路一/8", last().getId());
        controller.pickFlag(state.getFlags().get(1));
        assertEquals("线路二/8", last().getId());
        int asked = requests.size();
        assertFalse(controller.retryShownFailure());
        assertEquals(asked, requests.size());
    }

    @Test
    public void withOneLineBothFailuresSayWhereToPressPickedOrNot() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressFails();
        assertEquals("此线路暂时无法连接\n可在选集里再点这一集重试", shown());
        controller.onPlaybackResult(new PlaybackResult<>(last(), new Result()));
        assertEquals("此线路暂时没有可播放内容\n可在选集里再点这一集重试", shown());
        controller.retryShownFailure();
        addressArrives();
        playerFails("连接超时");
        assertEquals("连接超时\n可在选集里再点这一集重试", shown());
        // Picked by that press: there is no other line to pick, so the text for that never shows.
        for (String text : errors) assertFalse(text, text.contains(VodPlaybackController.PICKED_LINE_HINT.trim()));
    }

    @Test
    public void aPickedLineThatIsLeftAloneSaysTheSame() {
        // Two lines in the kept copy, 线路二 picked; the source's own answer lists only that one.
        saved("线路一", "第3集");
        openCached(line("线路一", 10), line("线路二", 10));
        controller.pickFlag(state.getFlags().get(1));
        open(fresh("线路二", 10));
        assertEquals(1, state.getFlags().size());
        addressFails();
        assertEquals("此线路暂时无法连接" + VodPlaybackController.ONLY_LINE_HINT, shown());
        assertTrue("it stays, as a picked line does", searches.isEmpty());
    }

    @Test
    public void theLoginNoticeOfAnOnlyLineHasNeitherSentenceAndCanBePressed() {
        DriveLogins.setScanned(family -> false);
        String notice = "夸克网盘还没有登录\n源提示：还没有配置夸克 Cookie，请先去配置中心登录夸克\n请在这个片源自己的配置中心登录";
        saved("夸克1", "第5集");
        open(line("夸克1", 24));
        sourceSays("还没有配置夸克 Cookie，请先去配置中心登录夸克");
        assertEquals(notice, shown());
        // Scanned in since: the press asks again.
        assertTrue(controller.retryShownFailure());
        assertEquals(2, requests.size());
        sourceSays("还没有配置夸克 Cookie，请先去配置中心登录夸克");
        assertEquals("picked by the press", notice, shown());
    }

    /** 其余线路需要先登录 of a line that is alone: scanned in since, it fails otherwise, and was named as the other one. */
    @Test
    public void anOnlyLineRefusedForItsLoginIsNotTheOtherOneAfterwards() {
        DriveLogins.setScanned(family -> false);
        saved("夸克1", "第5集");
        open(line("夸克1", 24));
        sourceSays("还没有配置夸克 Cookie，请先去配置中心登录夸克");
        assertTrue(controller.retryShownFailure());
        addressFails();
        assertEquals("此线路暂时无法连接" + VodPlaybackController.ONLY_LINE_HINT, shown());
    }

    @Test
    public void theLoginNoticeOfAPickedLineOfSeveralIsAsBefore() {
        DriveLogins.setScanned(family -> false);
        saved("线路一", "第5集");
        open(line("线路一", 24), line("夸克1", 24));
        controller.pickFlag(state.getFlags().get(1));
        sourceSays("还没有配置夸克 Cookie，请先去配置中心登录夸克");
        assertEquals("夸克网盘还没有登录\n源提示：还没有配置夸克 Cookie，请先去配置中心登录夸克\n请在这个片源自己的配置中心登录" + VodPlaybackController.PICKED_LINE_HINT, shown());
    }

    @Test
    public void lookingElsewhereForAnEpisodeIsNoFailureToPressFor() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 12));
        assertEquals("本片源没有第20集，正在查找其他片源", shown());
        assertFalse(controller.retryShownFailure());
        assertTrue(requests.isEmpty());
    }

    @Test
    public void theSpinnerBelongsOnScreenWhileAnAddressIsAwaited() {
        assertFalse(controller.isAddressAwaited());
        saved("线路一", "第5集");
        open(line("线路一", 24));
        assertTrue(controller.isAddressAwaited());
        addressArrives();
        assertFalse("the player has it", controller.isAddressAwaited());
        controller.playbackError("stalled");
        assertTrue("asked again after a stall", controller.isAddressAwaited());
        addressFails();
        assertFalse("given up: the failure shows", controller.isAddressAwaited());
        controller.retryShownFailure();
        assertTrue(controller.isAddressAwaited());
        now += 2 * 60 * 60_000L;
        addressFails();
        assertEquals("an old detail is asked first", 1, freshDetails);
        assertTrue("nothing has been given up yet", controller.isAddressAwaited());
    }

    /** Bilibili comes last (user 2026-12-26): it answered first, and the source that has the film came after it. */
    @Test
    public void bilibiliIsOnlyTriedWhenNoOtherSourceHasTheTitle() {
        saved("线路", "第2集");
        open(line("线路", 5));
        addressFails();
        assertEquals(List.of("QA"), searches);
        otherSource("哔哩");
        assertEquals("nothing is tried yet", KEY, key);
        otherSource("other");
        assertEquals("other", key);
    }

    @Test
    public void bilibiliIsTriedOnceAllTheOthersHaveAnsweredWithoutIt() {
        saved("线路", "第2集");
        open(line("线路", 5));
        addressFails();
        assertEquals(List.of("QA"), searches);
        otherSource("哔哩");
        controller.onSearchFinished();
        assertEquals("哔哩", key);
    }

    /** Opened from the search, whose page closes over a title without a detail: not over a source tried in place of a failed one (2026-12-26, found in review). */
    @Test
    public void aSourceTriedInPlaceOfAFailedOneThatHasNothingDoesNotCloseThePage() {
        fromCollect = true;
        saved("线路", "第2集");
        open(line("线路", 5));
        addressFails();
        otherSource("qb");
        assertEquals("qb", key);
        openNothing();
        assertEquals(0, finished);
        otherSource("other");
        assertEquals("other", key);
    }

    private void refused() {
        controller.playbackError("HTTP 403", false, true);
    }

    @Test
    public void aRefusedAddressIsAskedForAnewTwiceTheSecondTimeAfterAPause() {
        session = true;
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressArrives();
        assertTrue("nothing has played", controller.isUntried());
        refused();
        assertEquals("at once", 2, requests.size());
        addressArrives();
        refused();
        assertEquals(2, requests.size());
        assertEquals(VodPlaybackController.REFUSED_PAUSE_MS, scheduledMs);
        assertTrue("the spinner stands", controller.isAddressAwaited());
        scheduled.run();
        assertEquals(3, requests.size());
        assertEquals("线路一", last().getFlag());
        addressArrives();
        refused();
        assertEquals("then the next line", "线路二", last().getFlag());
        assertEquals(List.of("线路二"), switched);
    }

    @Test
    public void whateverIsPressedDuringThePauseTakesItsPlace() {
        searched();
        session = true;
        for (int press = 0; press < 5; press++) {
            controller.reset();
            requests.clear();
            saved("线路一", "第5集");
            open(line("线路一", 24), line("线路二", 24));
            addressArrives();
            refused();
            addressArrives();
            refused();
            Runnable due = scheduled;
            assertNotNull(due);
            if (press == 3) state.appendSources(List.of(cardOf("qb")));
            switch (press) {
                case 0 -> controller.selectEpisode(state.getFlag().getEpisodes().get(7));
                case 1 -> controller.pickFlag(state.getFlags().get(1));
                case 2 -> pickSource("qb");
                case 3 -> controller.manualSwitchSource();
                default -> controller.reset();
            }
            assertNull("press " + press, scheduled);
            int asked = requests.size();
            // One that was on its way all the same.
            due.run();
            assertEquals("press " + press, asked, requests.size());
            key = KEY;
        }
    }

    /** Refused twice: the second new address is waited for. */
    private Runnable pausing() {
        session = true;
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressArrives();
        refused();
        addressArrives();
        refused();
        assertEquals(2, requests.size());
        return scheduled;
    }

    /** A cast that begins in that second has the player: refresh() would stop it. */
    @Test
    public void thePauseEndsWithoutAWordWhenAnotherPageHasThePlayer() {
        Runnable due = pausing();
        session = false;
        due.run();
        assertEquals(2, requests.size());
        assertFalse(controller.isAddressAwaited());
        controller.refresh();
        assertEquals("seen again the page asks", 3, requests.size());
    }

    @Test
    public void theSameAddressStartedOnceMoreInThePauseCostsNoRetry() {
        Runnable due = pausing();
        refused();
        assertTrue(errors.isEmpty());
        assertSame(due, scheduled);
        due.run();
        assertEquals("the new address is asked for all the same", 3, requests.size());
        assertEquals("线路一", last().getFlag());
    }

    @Test
    public void anotherSourceAskedForInThePauseIsStillWaitedFor() {
        Runnable due = pausing();
        controller.manualSwitchSource();
        assertEquals(1, searches.size());
        due.run();
        otherSource("qb");
        assertEquals("qb", key);
    }

    /** The page is made anew within that second (another font size): the state is kept, the clock of the old page is not. */
    @Test
    public void aPageMadeAnewInThePauseAsksItself() {
        pausing();
        controller.release();
        assertNull(scheduled);
        makePage();
        assertTrue(controller.isAddressAwaited());
        controller.onPlaybackServiceReady();
        assertEquals(3, requests.size());
        controller.onPlaybackServiceReady();
        assertEquals("once", 3, requests.size());
    }

    @Test
    public void anEpisodeThatHasPlayedIsNoneToTakeARefusalFor() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        controller.playbackReady();
        assertFalse(controller.isUntried());
        // The source gives it another address: the same episode still.
        controller.updateVod(vodOf(fresh("线路一", 24)));
        controller.refresh();
        addressArrives();
        assertFalse(controller.isUntried());
        controller.selectEpisode(state.getFlag().getEpisodes().get(7));
        addressArrives();
        assertTrue(controller.isUntried());
    }

    private static Vod vodOf(Flag... lines) {
        Vod vod = new Vod() {
            @Override public String getName() { return "QA"; }
            @Override public String getId() { return ID; }
        };
        vod.getFlags().addAll(List.of(lines));
        return vod;
    }

    /** Its year forgotten, a remake of the same name would be taken for it by itself. */
    @Test
    public void aSourcePickedByHandThatTellsNoYearKeepsTheOneKnown() {
        saved("线路", "第2集");
        open(line("线路", 5));
        state.setYear("2019");
        pickSource("qb");
        open(line("线路", 5));
        assertEquals("2019", state.getYear());
        pickedYear = "2021";
        pickSource("qc");
        assertEquals("what the card picked says goes before", "2021", state.getYear());
        open(line("线路", 5));
        assertEquals("2021", state.getYear());
    }

    /** The title being watched went with the page when the source picked for it had nothing. */
    @Test
    public void aSourcePickedByHandThatDoesNotOpenLeavesThePageAndTheWayBack() {
        for (boolean collect : new boolean[]{false, true}) {
            fromCollect = collect;
            saved("线路一", "第5集");
            open(line("线路一", 12));
            String first = key;
            pickSource("qb");
            openFailing();
            assertEquals(0, finished);
            assertTrue(errors.toString(), errors.get(errors.size() - 1).contains("打不开"));
            assertEquals("the one that was left can be picked", first, state.getSources().get(0).getSiteKey());
            assertFalse(state.isAutoFallback());
            int asked = requests.size();
            controller.selectSource(state.getSources().get(0));
            open(line("线路一", 12));
            assertEquals("on the episode that was watched", "线路一/5", last().getId());
            assertEquals(asked + 1, requests.size());
            controller.reset();
            key = first;
        }
    }

    /** From Home and the history a source that answers with nothing at all had the others tried, or the page emptied. */
    @Test
    public void aSourcePickedByHandThatSaysNothingLeavesThePageToo() {
        searched();
        saved("线路一", "第5集");
        open(line("线路一", 12));
        otherSource("qc");
        pickSource("qb");
        stops = cancelled = 0;
        openNothing();
        assertEquals("nothing is tried by itself", "qb", key);
        assertTrue(searches.isEmpty());
        assertTrue(shown(), shown().contains("打不开"));
        assertTrue(controller.isUnopened());
        assertEquals("the film of the source before is out of the player", 1, stops);
        assertEquals("a page that was to be emptied is not", 1, cancelled);
        assertEquals("no row of the seasons of the source before", List.of(), seasonRow);
        pickSource("qc");
        assertFalse(controller.isUnopened());
        open(line("线路一", 12));
        assertEquals("线路一/5", last().getId());
    }

    /** An episode that never began to play is in no history, and with 无痕 none is. */
    @Test
    public void theSourceThatWasLeftOpensOnTheEpisodeThatWasPicked() {
        searched();
        saved("线路一", "第5集");
        open(line("线路一", 12));
        controller.selectEpisode(state.getFlag().getEpisodes().get(7));
        saved.setPosition(600_000);
        saved.setDuration(1_200_000);
        pickSource("qb");
        openFailing();
        pickSource("qc");
        openFailing();
        // What the database still has of it.
        saved("线路一", "第5集");
        saved.setPosition(C.TIME_UNSET);
        controller.selectSource(state.getSources().get(0));
        assertEquals(KEY, key);
        open(line("线路一", 12));
        assertEquals("线路一/8", last().getId());
        assertEquals(600_000, saved.getPosition());
    }

    @Test
    public void theSourceLeftLastStandsFirstAndAloneSaysSo() {
        searched();
        saved("线路一", "第5集");
        open(line("线路一", 12));
        for (String site : List.of("qb", "qc", "qd")) state.appendSources(List.of(cardOf(site)));
        pickSource("qb");
        openFailing();
        assertEquals(List.of(KEY + " 刚才的片源", "qb 全12集", "qc 全12集", "qd 全12集"), cards());
        pickSource("qc");
        open(line("线路一", 12));
        pickSource("qd");
        openFailing();
        assertEquals("the one watched last, and the one before says nothing any more", List.of("qc 刚才的片源", KEY + " ", "qb 全12集", "qd 全12集"), cards());
        // More are found, as VodFallbackPolicy takes them: one that had failed before is taken out, and the order made anew.
        state.getSources().remove(0);
        state.appendSources(List.of(cardOf("qe")));
        controller.offerLeft();
        assertEquals(List.of("qc 刚才的片源", KEY + " ", "qb 全12集", "qd 全12集", "qe 全12集"), cards());
        // Gone back to, it does not open any more: it is no way back.
        controller.selectSource(state.getSources().get(0));
        openFailing();
        assertEquals("nor marked", List.of("qc ", KEY + " ", "qb 全12集", "qd 全12集", "qe 全12集"), cards());
    }

    private List<String> cards() {
        return state.getSources().stream().map(item -> item.getSiteKey() + " " + item.getRemarks()).toList();
    }

    /** Another font size makes the page anew over the same state: it closed, taking the title with it. */
    @Test
    public void aPageMadeAnewOverASourceThatDidNotOpenStays() {
        searched();
        saved("线路一", "第5集");
        open(line("线路一", 12));
        pickSource("qb");
        openFailing();
        controller.release();
        makePage();
        openFailing();
        assertEquals(0, finished);
        assertEquals(KEY, state.getSources().get(0).getSiteKey());
        controller.selectSource(state.getSources().get(0));
        open(line("线路一", 12));
        assertEquals("线路一/5", last().getId());
    }

    /** What a plugin tells of the title belongs to the source in hand, and the history on the page to the one before. */
    @Test
    public void anUpdateWithoutLinesInHandTouchesNoHistory() {
        saved("线路一", "第5集");
        open(line("线路一", 12));
        pickSource("qb");
        openFailing();
        Vod item = vodOf(line("线路一", 12));
        item.setPic("https://example.com/other.jpg");
        controller.updateVod(item);
        assertFalse(state.hasFlags());
        assertFalse("https://example.com/other.jpg".equals(saved.getVodPic()));
    }

    /** The phone's page pulled down: the source answers this time. */
    @Test
    public void aSourceThatDidNotOpenCanBeAskedOnceMore() {
        saved("线路一", "第5集");
        open(line("线路一", 12));
        pickSource("qb");
        openFailing();
        int asked = details;
        controller.reopen();
        assertEquals(asked + 1, details);
        open(line("线路一", 12));
        assertEquals("线路一/5", last().getId());
        assertEquals("qb", last().getKey());
        assertFalse(controller.isUnopened());
    }

    @Test
    public void aSourcePickedByHandShowsTheSpinnerAtOnce() {
        searched();
        saved("线路一", "第5集");
        open(line("线路一", 12));
        pickSource("qb");
        openFailing();
        spinners = 0;
        pickSource("qc");
        assertEquals("not the failure of the one before", 1, spinners);
    }

    /** 正片 on the source before, 国语版 and 粤语版 on this one: the spinner of the pick turned for good. */
    @Test
    public void aPickWhoseEpisodesAreCalledOtherwiseOpensOnTheFirst() {
        searched();
        saved("线路一", "正片");
        open(line("线路一", "正片"));
        saved.setPosition(600_000);
        saved.setDuration(1_200_000);
        pickSource("qb");
        int asked = requests.size();
        open(line("线路一", "HD国语", "HD粤语"));
        assertEquals(asked + 1, requests.size());
        assertEquals("HD国语", state.getEpisode().getName());
        assertEquals("another file: from its start", C.TIME_UNSET, state.getHistory().getPosition());
    }

    /** The page may be new, or emptied for a source tried before: what it has is shown before the words are. */
    @Test
    public void aSourceThatDoesNotOpenShowsThePageItself() {
        searched();
        saved("线路一", "第5集");
        open(line("线路一", 12));
        cancelled = 0;
        qualities = true;
        pickSource("qb");
        assertEquals("nor is it emptied while the pick is awaited", 1, cancelled);
        drawn.clear();
        openFailing();
        assertEquals(List.of("unopened"), drawn);
        assertFalse("the qualities were those of the film before", qualities);
    }

    @Test
    public void whatIsSetWithoutLinesInHandIsNotPutOnTheSourceBefore() {
        saved("线路一", "第5集");
        open(line("线路一", 12));
        assertTrue(controller.isOpened());
        boolean reversed = saved.isRevSort();
        pickSource("qb");
        assertFalse("not yet", controller.isOpened());
        controller.setRevSort(!reversed);
        openFailing();
        assertFalse(controller.isOpened());
        controller.setRevSort(!reversed);
        controller.setOpening(90_000);
        saved.setPosition(600_000);
        controller.replay();
        assertEquals(600_000, saved.getPosition());
        assertEquals(reversed, saved.isRevSort());
        assertTrue(saved.getLineOpening() <= 0);
    }

    /** Moved on by hand a moment before: the time had last been noted before that. */
    @Test
    public void theWayBackGoesOnWhereTheFilmWasLast() {
        searched();
        saved("线路一", "第5集");
        saved.setPosition(60_000);
        saved.setDuration(1_200_000);
        open(line("线路一", 12));
        addressArrives();
        playerPosition = 900_000;
        pickSource("qb");
        playerPosition = 0;
        openFailing();
        saved("线路一", "第5集");
        saved.setPosition(60_000);
        controller.selectSource(state.getSources().get(0));
        open(line("线路一", 12));
        assertEquals(900_000, saved.getPosition());
    }

    @Test
    public void theMarkGoesOnceASourceHasOpened() {
        searched();
        saved("线路一", "第5集");
        open(line("线路一", 12));
        for (String site : List.of("qb", "qc")) state.appendSources(List.of(cardOf(site)));
        pickSource("qb");
        openFailing();
        drawnSources.clear();
        controller.selectSource(state.getSources().get(0));
        open(line("线路一", 12));
        assertEquals("the one that plays is not the one just left", List.of(KEY + " ", "qb 全12集", "qc 全12集"), cards());
        assertEquals("and is drawn so", 1, drawnSources.size());
    }

    /** A source can write anything on its cards. */
    @Test
    public void aCardThatHappensToSayTheSameIsNoneOfOurs() {
        searched();
        saved("线路一", "第5集");
        open(line("线路一", 12));
        Vod odd = cardOf("qc");
        odd.setRemarks(VodPlaybackState.LEFT_REMARK);
        state.appendSources(List.of(odd));
        pickSource("qb");
        openFailing();
        assertEquals(List.of(KEY + " 刚才的片源", "qc 刚才的片源"), cards());
        controller.selectSource(state.getSources().get(0));
        open(line("线路一", 12));
        assertEquals(List.of(KEY + " ", "qc 刚才的片源"), cards());
    }

    /** A plugin has the detail asked for again (RefreshEvent.DETAIL) and the source has nothing to say this time. */
    @Test
    public void aDetailAskedForAnewThatIsEmptyLeavesWhatIsOpen() {
        for (boolean picked : new boolean[]{false, true}) {
            controller.reset();
            searched();
            saved("线路一", "第5集");
            open(line("线路一", 12));
            if (picked) {
                pickSource("qb");
                open(line("线路一", 12));
            }
            addressArrives();
            controller.playbackReady();
            String playing = key;
            stops = 0;
            controller.refreshDetail();
            if (picked) openFailing();
            else openNothing();
            assertEquals(playing, key);
            assertEquals(0, finished);
            assertEquals(0, stops);
            assertFalse(controller.isUnopened());
            assertTrue(state.hasFlags());
            assertTrue(searches.isEmpty());
            // Another font size: the page made anew is given that empty answer, and has nothing drawn yet.
            controller.release();
            makePage();
            drawn.clear();
            if (picked) openFailing();
            else openNothing();
            assertEquals(List.of("detail"), drawn);
            assertEquals("第5集", state.getEpisode().getName());
            assertEquals(0, finished);
        }
    }

    /** The lines are the very ones that were turned round for the page before. */
    @Test
    public void aPageMadeAnewKeepsTheOrderOfTheEpisodes() {
        for (boolean empty : new boolean[]{false, true}) {
            controller.reset();
            saved("线路一", "第5集");
            saved.setRevSort(true);
            Vod item = vodOf(line("线路一", 12));
            controller.onDetailResult(new VodDetailResult(key, ID, Result.vod(item)));
            assertEquals("第12集", state.getFlag().getEpisodes().get(0).getName());
            controller.release();
            makePage();
            if (empty) openNothing();
            else controller.onDetailResult(new VodDetailResult(key, ID, Result.vod(item)));
            assertEquals("第12集", state.getFlag().getEpisodes().get(0).getName());
            assertEquals("第5集", state.getEpisode().getName());
        }
        saved.setRevSort(false);
    }

    /** 第20集 was looked for elsewhere when a line of this source was picked: what is watched since goes along to the next one. */
    @Test
    public void anEpisodeNoLongerLookedForIsNotTakenAlong() {
        openedForAnEpisodeItLacks();
        controller.pickFlag(state.getFlags().get(0));
        String here = state.getEpisode().getName();
        pickSource("qe");
        open(line("线路A", 24));
        assertEquals(here, state.getEpisode().getName());
    }

    /** Bilibili stood first only as the way back. */
    @Test
    public void theSourceThatComesLastIsLastAgainOnceAnotherHasOpened() {
        searched();
        saved("线路一", "第5集");
        open(line("线路一", 12));
        state.appendSources(List.of(cardOf("qb"), cardOf("qc")));
        pickSource("qb");
        Vod last = new Vod() {
            @Override public String getName() { return "QA"; }
            @Override public String getId() { return "BV1"; }
        };
        last.setSite(Site.get("bili", "哔哩哔哩"));
        last.setRemarks(VodPlaybackState.LEFT_REMARK);
        state.setLeft(last, last, config);
        openFailing();
        assertEquals("bili", state.getSources().get(0).getSiteKey());
        pickSource("qc");
        open(line("线路一", 12));
        assertEquals("bili", state.getSources().get(state.getSources().size() - 1).getSiteKey());
    }

    /** Remade in the pause (another font size) the page forgot that the line had been picked, and how often it had been asked. */
    @Test
    public void aPageMadeAnewKeepsThePickAndTheCountOfRetries() {
        session = true;
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        controller.pickFlag(state.getFlags().get(1));
        addressArrives();
        refused();
        addressArrives();
        refused();
        int asked = requests.size();
        controller.release();
        makePage();
        controller.onPlaybackServiceReady();
        assertEquals(asked + 1, requests.size());
        addressArrives();
        refused();
        assertEquals("not asked a third time over", asked + 1, requests.size());
        assertTrue("and no other line is tried", switched.isEmpty());
        assertTrue(shown(), shown().contains("已停在你选的线路"));
    }

    @Test
    public void aTitleThatDoesNotOpenClosesItsPageWithTheReason() {
        openFailing();
        assertEquals(1, finished);
        assertTrue(reasons.toString(), reasons.get(0).startsWith("《QA》打不开："));
        assertTrue("said once, behind the page", notices.isEmpty());
    }

    @Test
    public void aTitleOpenedFromTheSearchThatHasNothingStillClosesThePage() {
        fromCollect = true;
        openNothing();
        assertEquals(1, finished);
    }

    /** The user picks another source of the same title from the list. */
    private void pickSource(String site) {
        controller.selectSource(cardOf(site));
    }

    /** The others were looked for in the configuration in use, as they are before one can be picked. */
    private void searched() {
        state.setSearchConfig(config);
    }

    private Vod cardOf(String site) {
        Vod vod = new Vod() {
            @Override public String getName() { return "QA"; }
            @Override public String getId() { return ID; }
            @Override public String getYear() { return pickedYear; }
        };
        vod.setSite(Site.get(site, site.toUpperCase()));
        vod.setRemarks("全12集");
        return vod;
    }

    /**
     * From the change of source on the key is the new one's, while the lines and cards on screen stay the old one's until
     * the new detail is there. Whatever is pressed in between asks nothing, and the new source opens as without the press.
     */
    private void pressedWhileTheNewSourcesDetailIsAwaited(java.util.function.BiConsumer<Flag, Episode> press) {
        saved("线路一", "第5集");
        saved.setPosition(600_000);
        saved.setDuration(1_200_000);
        open(line("线路一", 24), line("线路二", 24));
        addressArrives();
        controller.playbackReady();
        Flag shownLine = state.getFlags().get(1);
        Episode shownCard = state.getFlags().get(0).getEpisodes().get(7);
        int asked = requests.size();
        pickSource("other");
        press.accept(shownLine, shownCard);
        assertEquals("nothing of the old source under the new one's key", asked, requests.size());
        open(line("线路一", 24), line("线路二", 24));
        assertEquals(asked + 1, requests.size());
        assertEquals("other", last().getKey());
        assertEquals("the episode that was watched", "线路一/5", last().getId());
        assertEquals("where it was", 600_000, stored.get("other@@@1@@@0").getPosition());
        addressFails();
        assertEquals("no line was picked", "线路二", last().getFlag());
    }

    @Test
    public void theNextEpisodeIsNotAskedOfASourceWhoseDetailIsAwaited() {
        pressedWhileTheNewSourcesDetailIsAwaited((line, card) -> controller.nextEpisode(true));
    }

    @Test
    public void theEpisodeBeforeIsNotAskedOfASourceWhoseDetailIsAwaited() {
        pressedWhileTheNewSourcesDetailIsAwaited((line, card) -> controller.prevEpisode(true));
    }

    @Test
    public void aCardOfTheOldSourceIsNotAskedOfTheNewOne() {
        pressedWhileTheNewSourcesDetailIsAwaited((line, card) -> controller.selectEpisode(card));
    }

    @Test
    public void aLineOfTheOldSourceIsNotAskedOfTheNewOne() {
        pressedWhileTheNewSourcesDetailIsAwaited((line, card) -> controller.pickFlag(line));
    }

    /** 刷新, and the page come back to while the player belongs to another. */
    @Test
    public void aRefreshDoesNotAskTheOldSourcesEpisodeOfTheNewOne() {
        pressedWhileTheNewSourcesDetailIsAwaited((line, card) -> controller.refresh());
    }

    /** The app's own change of source; the way back to the first one (whenOtherSourcesLackItToo…) is not lost by the press. */
    @Test
    public void aCardPressedWhileTheAppTriesAnotherSourceDoesNotEndTheSearchForTheEpisode() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        Flag first = line("线路一", 12);
        open(first);
        otherSource("qb");
        assertEquals("qb", key);
        controller.selectEpisode(first.getEpisodes().get(2));
        assertTrue(requests.isEmpty());
        open(line("线路A", 10));
        controller.onSearchFinished();
        assertEquals(KEY, key);
        open(line("线路一", 12));
        assertEquals("线路一/12", last().getId());
        assertEquals(List.of("其他片源也没有第20集，改为播放第12集"), notices);
    }

    /** An address, with the line the source itself names in its answer. */
    private static Result naming(String line) {
        Result result = new Result();
        result.setFlag(line);
        result.setUrl("http://127.0.0.1/" + line);
        return result;
    }

    /** Asked as 夸克1, answered as 夸克: the request says which line was asked, the answer's own name is for its parser. */
    @Test
    public void anAnswerThatNamesAnotherLineIsPlayed() {
        saved("夸克1", "第5集");
        open(line("夸克1", 24), line("线路二", 24));
        VodPlayRequest asked = last();
        Result answer = naming("夸克");
        controller.onPlaybackResult(new PlaybackResult<>(asked, answer));
        assertFalse("the spinner goes", controller.isAddressAwaited());
        assertEquals(asked, state.getPlayingRequest());
        assertEquals("夸克1", state.getFlag().getFlag());
        assertEquals("left as the source gave it", "夸克", answer.getFlag());
        assertEquals(1, requests.size());
        assertTrue(errors.isEmpty());
    }

    @Test
    public void anAnswerThatNamesAnotherLineIsPreparedAheadToo() {
        preloading = true;
        saved("夸克1", "第5集");
        open(line("夸克1", 24));
        addressArrives();
        assertEquals("夸克1/6", preloads.get(0).getId());
        controller.onPreloadResult(new PlaybackResult<>(preloads.get(0), naming("夸克")));
        controller.nextEpisode(true);
        assertEquals("no need to ask", 1, requests.size());
        assertEquals("夸克1/6", state.getPlayingRequest().getId());
    }

    @Test
    public void noAnswerAtAllIsAFailureLikeAnyOther() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        controller.onPlaybackResult(new PlaybackResult<>(last(), null));
        assertEquals("a quick one is asked once more", 2, requests.size());
        controller.onPlaybackResult(new PlaybackResult<>(last(), null));
        assertEquals("线路二/5", last().getId());
        now += VodPlaybackController.QUICK_FAILURE_MS + 1;
        controller.onPlaybackResult(new PlaybackResult<>(last(), null));
        assertEquals("此线路暂时无法连接", shown());
        assertFalse(controller.isAddressAwaited());
        assertTrue(controller.retryShownFailure());
    }

    /** What the app calls off itself never gets this far (ViewModelTaskRunner): these are a source's own words. */
    @Test
    public void aSourceThatSpeaksOfACancelledCallHasFailedToo() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        sourceSays("java.io.IOException: Canceled");
        assertEquals("线路二/5", last().getId());
        sourceSays("thread interrupted");
        assertEquals("此线路暂时无法连接", shown());
        assertFalse(controller.isAddressAwaited());
    }

    @Test
    public void anAnswerToAnOlderRequestIsDroppedQuietly() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        VodPlayRequest older = last();
        controller.nextEpisode(true);
        controller.onPlaybackResult(new PlaybackResult<>(older, naming("线路一")));
        controller.onPlaybackResult(new PlaybackResult<>(older, naming("别的线路")));
        controller.onPlaybackResult(new PlaybackResult<>(older, null));
        controller.onPlaybackResult(new PlaybackResult<>(older, null, new java.io.IOException("connection reset")));
        controller.onPlaybackResult(new PlaybackResult<>(older, null, new java.io.IOException("Canceled")));
        assertEquals(2, requests.size());
        assertTrue(errors.isEmpty());
        assertTrue("the newer one is still awaited", controller.isAddressAwaited());
        addressArrives();
        assertEquals("线路一/6", state.getPlayingRequest().getId());
    }

    /** What is asked for stays in the lists whatever the source's detail brings meanwhile: the answer has an episode to go to. */
    @Test
    public void theEpisodeAskedForStaysInTheListUntilItsAnswerIsThere() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10), line("线路二", 10));
        open(named("线路二", "第1集", "第2集"));
        addressArrives();
        assertEquals("线路一/3", state.getPlayingRequest().getId());
        assertFalse(controller.isAddressAwaited());
    }

    private static int numberOf(String config) {
        return config.equals("配置一") ? 0 : config.hashCode();
    }

    /** What the player reports reaches the page only while the film is its own (PlaybackActivity.isOwner). */
    private void filmReports(Runnable report) {
        if (screen.isOwner()) report.run();
    }

    /** A configuration starts loading: the one in use once more, or another in its place. Its sources are not there yet. */
    private void configLoads(String address) {
        config = address;
        configReady = false;
        new VodConfig().config(null);
    }

    /** The load is over; what waited for it goes on. */
    private void configIsThere() {
        configReady = true;
        Runnable waiting = configWait;
        configWait = null;
        if (waiting != null) waiting.run();
    }

    private void configLoadedAnew() {
        configLoads(config);
        configIsThere();
    }

    private void configReplaced() {
        configLoads("配置二");
        configIsThere();
    }

    @Test
    public void anAddressFromBeforeTheConfigurationWasLoadedAnewIsAskedForAgain() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        configLoads(config);
        addressArrives();
        assertEquals("its sources are not there yet", 1, requests.size());
        assertTrue(controller.isAddressAwaited());
        configIsThere();
        assertEquals(2, requests.size());
        assertEquals("线路一/5", last().getId());
        addressArrives();
        assertEquals("线路一/5", state.getPlayingRequest().getId());
        assertFalse(controller.isAddressAwaited());
        assertTrue(errors.isEmpty());
    }

    @Test
    public void aFailureFromBeforeTheConfigurationWasLoadedAnewIsNotHeldAgainstTheLine() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        configLoadedAnew();
        addressFails();
        assertEquals(2, requests.size());
        assertEquals("线路一/5", last().getId());
        assertTrue(errors.isEmpty());
        // One since then counts as ever: quick, so it is asked once more, then the next line.
        addressHiccups();
        assertEquals("线路一/5", last().getId());
        addressHiccups();
        assertEquals("线路二/5", last().getId());
    }

    /** Every load left the page dead, long over or not: what it asked later was dropped as well. */
    @Test
    public void anEpisodePressedAfterTheConfigurationWasLoadedAnewPlays() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        controller.playbackReady();
        configLoadedAnew();
        controller.nextEpisode(true);
        assertEquals("线路一/6", last().getId());
        assertEquals(2, requests.size());
        addressArrives();
        assertEquals("线路一/6", state.getPlayingRequest().getId());
        // While it loads the press waits for it, with the spinner on screen.
        configLoads(config);
        controller.nextEpisode(true);
        assertEquals(2, requests.size());
        assertTrue(controller.isAddressAwaited());
        configIsThere();
        assertEquals("线路一/7", last().getId());
        addressArrives();
        assertEquals("线路一/7", state.getPlayingRequest().getId());
        assertTrue(errors.isEmpty());
    }

    @Test
    public void aDetailFromBeforeTheConfigurationWasLoadedAnewIsAskedForAgain() {
        saved("线路一", "第5集");
        configLoads(config);
        open(line("线路一", 24));
        assertEquals("its sources are not there yet", 0, details);
        configIsThere();
        assertEquals(1, details);
        assertTrue(requests.isEmpty());
        open(line("线路一", 24));
        assertEquals("线路一/5", last().getId());
        assertEquals(0, finished);
    }

    @Test
    public void anAddressAwaitedWhenTheConfigurationIsReplacedEndsInWords() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        configReplaced();
        addressArrives();
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED), errors);
        assertFalse("the spinner goes", controller.isAddressAwaited());
        assertEquals(null, state.getPlayingRequest());
        assertEquals("nothing is asked of the other configuration's sources", 1, requests.size());
        assertTrue(switched.isEmpty());
        assertTrue(searches.isEmpty());
    }

    @Test
    public void anEpisodePressedAfterTheConfigurationWasReplacedSaysSoAtOnce() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressArrives();
        controller.playbackReady();
        configReplaced();
        assertTrue("what plays goes on", errors.isEmpty());
        int spun = spinners;
        controller.nextEpisode(true);
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED), errors);
        assertEquals("nothing is asked of the other configuration's sources", 1, requests.size());
        assertEquals("nothing to wait for", spun, spinners);
        assertFalse(controller.isAddressAwaited());
        assertTrue(searches.isEmpty());
        // Pressed again it looks again.
        assertTrue(controller.retryShownFailure());
        assertEquals(2, errors.size());
        assertEquals(1, requests.size());
    }

    /** 切换失败，已保留原线路: the configuration that was taken for replaced is the one in use after all. */
    @Test
    public void anEpisodePressedOnceTheOldConfigurationIsBackPlays() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        configLoads("配置二");
        addressArrives();
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED), errors);
        configLoads("配置一");
        configIsThere();
        assertTrue(controller.retryShownFailure());
        assertEquals(2, requests.size());
        assertEquals("线路一/5", last().getId());
        addressArrives();
        assertEquals("线路一/5", state.getPlayingRequest().getId());
    }

    @Test
    public void aPageStillWaitingForItsDetailWhenTheConfigurationIsReplacedClosesWithWords() {
        saved("线路一", "第5集");
        configReplaced();
        open(line("线路一", 24));
        assertEquals(1, finished);
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED), reasons);
        assertEquals("nothing of it is taken up", 0, details);
        assertTrue(requests.isEmpty());
        assertFalse(state.hasFlags());
    }

    /** A pushed address and a file of the device are of no configuration: under another one they play as well. */
    @Test
    public void aPushedFilmIsAskedForAgainUnderAnotherConfiguration() {
        key = SiteApi.PUSH;
        saved.setKey(key + "@@@" + ID + "@@@0");
        saved("线路一", "第1集");
        open(line("线路一", 2));
        configReplaced();
        addressArrives();
        assertTrue(errors.isEmpty());
        assertEquals(2, requests.size());
        addressArrives();
        assertEquals("线路一/1", state.getPlayingRequest().getId());
        controller.nextEpisode(true);
        addressArrives();
        assertEquals("线路一/2", state.getPlayingRequest().getId());
        assertTrue(errors.isEmpty());
    }

    /** A start on the kept copy awaits two answers, and there is one wait for the configuration. */
    @Test
    public void theAddressAndTheSourcesDetailFromBeforeAreBothAskedForAgain() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10));
        configLoads(config);
        addressArrives();
        open(fresh("线路一", 10));
        assertEquals(1, requests.size());
        assertEquals(0, freshDetails);
        configIsThere();
        assertEquals(2, requests.size());
        assertEquals(1, freshDetails);
        addressArrives();
        open(fresh("线路一", 12));
        assertEquals("线路一/3", state.getPlayingRequest().getId());
        assertEquals(12, state.getFlags().get(0).getEpisodes().size());
        assertEquals("nothing is asked a third time", 2, requests.size());
        assertTrue(errors.isEmpty());
    }

    @Test
    public void theSourcesDetailComingAfterTheConfigurationWasReplacedLeavesWhatPlaysAlone() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10));
        addressArrives();
        controller.playbackReady();
        configReplaced();
        open(fresh("线路一", 10));
        assertTrue(errors.isEmpty());
        assertTrue(notices.isEmpty());
        assertEquals(0, finished);
        // Nor does a failure wait for another one.
        controller.playbackError("stalled");
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED), errors);
        assertFalse(controller.isAddressAwaited());
        assertEquals(1, requests.size());
    }

    @Test
    public void aFailureThatWaitsForTheSourcesDetailEndsInWordsWhenTheConfigurationIsReplaced() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10));
        addressFails();
        assertTrue(controller.isAddressAwaited());
        configReplaced();
        open(fresh("线路一", 10));
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED), errors);
        assertFalse(controller.isAddressAwaited());
        assertEquals(1, requests.size());
        assertEquals(0, finished);
    }

    /** An old detail is asked for again before a failure counts: of the configuration loaded anew, not of another one's source. */
    @Test
    public void anOldDetailIsAskedForOnlyUnderItsOwnConfiguration() {
        saved("线路一", "第5集");
        open(line("线路一", 24), line("线路二", 24));
        addressArrives();
        now += 2 * 60 * 60_000L;
        configLoadedAnew();
        controller.playbackError("HTTP 404");
        assertEquals(1, freshDetails);
        open(fresh("线路一", 24), fresh("线路二", 24));
        open(fresh("线路一", 24), fresh("线路二", 24));
        assertEquals("新/线路一/5", last().getId());
        addressArrives();
        now += 2 * 60 * 60_000L;
        int asked = freshDetails;
        controller.playbackReady();
        controller.nextEpisode(true);
        addressArrives();
        configReplaced();
        controller.playbackError("HTTP 404");
        assertEquals(asked, freshDetails);
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED), errors);
    }

    @Test
    public void aSourcePickedAfterTheConfigurationWasReplacedOpensAsEver() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        configReplaced();
        addressArrives();
        assertEquals(1, errors.size());
        pickSource("other");
        open(line("线路A", 24));
        assertEquals("other", last().getKey());
        assertEquals("线路A/5", last().getId());
        addressArrives();
        assertEquals("线路A/5", state.getPlayingRequest().getId());
        assertEquals(1, errors.size());
        // Its detail awaited when the configuration is replaced again: there are no lines to stay with.
        pickSource("another");
        configLoads("配置三");
        open(line("线路B", 24));
        assertEquals("the page the title was watched on stays with the words", 0, finished);
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED, VodPlaybackController.CONFIG_REPLACED), errors);
    }

    /** A plugin or a phone has the detail refreshed (/action?do=refresh&type=detail) while the page waits for an address. */
    @Test
    public void aDetailRefreshedFromOutsideLetsTheAddressAwaitedCome() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        controller.refreshDetail();
        open(line("线路一", 26), line("线路二", 24));
        addressArrives();
        assertEquals("线路一/5", state.getPlayingRequest().getId());
        assertFalse(controller.isAddressAwaited());
        assertEquals("the refreshed lines are there", 2, state.getFlags().size());
        assertEquals(26, state.getFlags().get(0).getEpisodes().size());
    }

    @Test
    public void anAddressThatFailsAfterTheRefreshIsAskedForAgainWithTheNewDetail() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        controller.refreshDetail();
        addressFails();
        assertTrue(errors.isEmpty());
        open(fresh("线路一", 24));
        assertEquals("新/线路一/5", last().getId());
        addressArrives();
        assertEquals("新/线路一/5", state.getPlayingRequest().getId());
    }

    /** The failure waited for the source's detail already: the refreshed one is as good. */
    @Test
    public void aFailureThatWaitsForTheDetailIsDealtWithAfterARefreshFromOutside() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10));
        addressFails();
        assertTrue(controller.isAddressAwaited());
        controller.refreshDetail();
        assertTrue("the spinner still stands for something", controller.isAddressAwaited());
        open(line("线路一", 10));
        assertEquals(2, requests.size());
        addressArrives();
        assertEquals("线路一/3", state.getPlayingRequest().getId());
    }

    @Test
    public void aPlayersFailureThatWaitsForTheDetailIsDealtWithAfterARefreshFromOutside() {
        saved("线路一", "第3集");
        openCached(line("线路一", 10));
        addressArrives();
        session = true;
        controller.playbackError("HTTP 404");
        assertEquals(2, spinners);
        controller.refreshDetail();
        assertTrue("the spinner still stands for something", controller.isAddressAwaited());
        open(line("线路一", 10));
        assertEquals(2, requests.size());
        addressArrives();
        assertEquals("线路一/3", state.getPlayingRequest().getId());
    }

    /** The film plays while its detail is refreshed; the next episode is pressed; the configuration is loaded anew. */
    @Test
    public void anAddressAwaitedSurvivesARefreshThatIsAskedForAgain() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        session = true;
        controller.playbackReady();
        controller.refreshDetail();
        controller.nextEpisode(true);
        configLoads(config);
        open(line("线路一", 24));
        configIsThere();
        open(line("线路一", 24));
        addressArrives();
        assertEquals("线路一/6", state.getPlayingRequest().getId());
        assertFalse(controller.isAddressAwaited());
    }

    /** Nothing awaited: the refresh starts over as it always did, the kept copy first. */
    @Test
    public void aRefreshWithNothingAwaitedIsAskedForAsBefore() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        session = true;
        controller.playbackReady();
        int asked = details;
        controller.refreshDetail();
        assertEquals(asked + 1, details);
        assertEquals(0, freshDetails);
        open(line("线路一", 26));
        assertEquals("线路一/5", state.getPlayingRequest().getId());
        assertEquals("what plays goes on", 1, requests.size());
    }

    private void openedForAnEpisodeItLacks() {
        saved("线路一", "第20集");
        saved.setPosition(600_000);
        saved.setDuration(2_400_000);
        open(line("线路一", 12));
        assertEquals("本片源没有第20集，正在查找其他片源", shown());
        assertEquals(List.of("QA"), searches);
    }

    /** A phone has the configuration loaded anew during the search for other sources, which ends with it. */
    @Test
    public void aSearchCutShortByTheConfigurationLoadedAnewIsStartedAgain() {
        openedForAnEpisodeItLacks();
        configLoadedAnew();
        controller.onSearchFinished();
        assertEquals(List.of("QA", "QA"), searches);
        assertTrue("nothing is said of sources never asked", notices.isEmpty());
        assertTrue(requests.isEmpty());
        otherSource("qb");
        open(line("线路A", 24));
        assertEquals("线路A/20", last().getId());
    }

    /** By title, the sources of another configuration do as well. */
    @Test
    public void aSearchCutShortByAnotherConfigurationGoesOnInItsSources() {
        openedForAnEpisodeItLacks();
        configReplaced();
        controller.onSearchFinished();
        assertEquals(List.of("QA", "QA"), searches);
        otherSource("qb");
        assertEquals("qb", key);
        assertEquals(numberOf("配置二"), controller.getConfigId());
        open(line("线路A", 24));
        assertEquals("线路A/20", last().getId());
        assertEquals(1, errors.size());
        assertTrue(notices.isEmpty());
    }

    @Test
    public void aSearchStartedAgainThatFindsNothingEndsAsAnyOther() {
        openedForAnEpisodeItLacks();
        configLoadedAnew();
        controller.onSearchFinished();
        controller.onSearchFinished();
        assertEquals(List.of("QA", "QA"), searches);
        assertEquals("线路一/12", last().getId());
        assertEquals(List.of("其他片源也没有第20集，改为播放第12集"), notices);
        controller.onSearchFinished();
        assertEquals("no going round", 2, searches.size());
        assertEquals(1, requests.size());
    }

    /** The way back to the first source is closed with its configuration: that is said, not that its closest episode plays. */
    @Test
    public void nothingFoundInAnotherConfigurationSaysTheConfigurationWasReplaced() {
        openedForAnEpisodeItLacks();
        configReplaced();
        controller.onSearchFinished();
        controller.onSearchFinished();
        assertEquals(VodPlaybackController.CONFIG_REPLACED, shown());
        assertTrue(notices.isEmpty());
        assertTrue(requests.isEmpty());
        assertFalse(controller.isAddressAwaited());
    }

    @Test
    public void theWayBackIsClosedAlsoAfterAnotherSourceWasTried() {
        openedForAnEpisodeItLacks();
        configLoads("配置二");
        // Found just before the load; its detail waits for the configuration, which has no such source.
        otherSource("qb");
        configIsThere();
        openNothing();
        assertEquals("the search under way was of the configuration before", List.of("QA", "QA"), searches);
        int asked = details;
        controller.onSearchFinished();
        assertEquals(VodPlaybackController.CONFIG_REPLACED, shown());
        assertEquals("qb", key);
        assertEquals(asked, details);
    }

    /** qb's lines lack it too and the page waits for more sources: that wait ends with the search as well. */
    @Test
    public void aPageWaitingForMoreSourcesHearsOfTheCutToo() {
        openedForAnEpisodeItLacks();
        otherSource("qb");
        open(line("线路A", 10));
        assertTrue(requests.isEmpty());
        configLoadedAnew();
        controller.onSearchFinished();
        assertEquals(List.of("QA", "QA"), searches);
        otherSource("qc");
        open(line("线路C", 24));
        assertEquals("线路C/20", last().getId());
    }

    /** With a source found and opened nothing waits, so nothing is searched; that one failing later is not left waiting either. */
    @Test
    public void aSearchCutShortUnneededIsMadeUpForOnceItIsNeeded() {
        openedForAnEpisodeItLacks();
        otherSource("qb");
        open(line("线路A", 24));
        addressArrives();
        configLoadedAnew();
        controller.onSearchFinished();
        assertEquals("nobody waits for it", 1, searches.size());
        controller.nextEpisode(true);
        assertEquals("线路A/21", last().getId());
        addressFails();
        assertEquals("no later batch is coming", 2, searches.size());
        otherSource("qc");
        open(line("线路C", 24));
        assertEquals("线路C/21", last().getId());
    }

    /** The search was over, but it never asked the sources of the configuration in use now. */
    /** One picked by hand is not left by itself, and the one before, of another configuration, cannot be gone back to. */
    /** The key of the source and the number of the title can stand for another film there. */
    @Test
    public void aSourceOfTheConfigurationBeforeIsNotAskedOnceMore() {
        saved("线路一", "第5集");
        open(line("线路一", 12));
        pickSource("qb");
        openFailing();
        configReplaced();
        int asked = details;
        controller.reopen();
        controller.refreshDetail();
        assertEquals(asked, details);
        assertEquals(VodPlaybackController.CONFIG_REPLACED, shown());
    }

    @Test
    public void aPickThatDoesNotOpenAfterTheConfigurationWasReplacedOffersNoneOfTheOneBefore() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        configReplaced();
        pickSource("qc");
        openNothing();
        assertTrue(searches.isEmpty());
        assertTrue(shown(), shown().contains("打不开"));
        assertTrue(state.getSources().isEmpty());
        assertEquals(0, finished);
    }

    /** Sources found before are of the configuration they were found in. */
    @Test
    public void sourcesOfAConfigurationReplacedAreNotOpened() {
        openedForAnEpisodeItLacks();
        otherSource("qb");
        otherSource("qc");
        controller.onSearchFinished();
        open(line("线路A", 24));
        addressArrives();
        configReplaced();
        controller.manualSwitchSource();
        assertEquals("qb", key);
        assertEquals(2, searches.size());
        otherSource("qd");
        assertEquals("qd", key);
    }

    @Test
    public void sourcesOfAConfigurationLoadedAnewAreStillGood() {
        openedForAnEpisodeItLacks();
        otherSource("qb");
        otherSource("qc");
        controller.onSearchFinished();
        open(line("线路A", 24));
        addressArrives();
        configLoadedAnew();
        controller.manualSwitchSource();
        assertEquals("qc", key);
        assertEquals(1, searches.size());
    }

    /** A phone puts another configuration in place while a film plays: the film is still this page's, and its end is heard. */
    @Test
    public void theEndOfAFilmIsHeardAfterTheConfigurationWasReplaced() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        filmReports(controller::playbackReady);
        configReplaced();
        filmReports(controller::playbackEnded);
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED), errors);
        assertFalse(controller.isAddressAwaited());
        assertEquals("another configuration's source is not asked", 1, requests.size());
    }

    @Test
    public void theFailureOfAFilmIsHeardAfterTheConfigurationWasReplaced() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        filmReports(controller::playbackReady);
        configReplaced();
        filmReports(() -> controller.playbackError("stalled"));
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED), errors);
    }

    @Test
    public void theProgressIsKeptWithTheHistoryOfItsOwnConfiguration() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        filmReports(controller::playbackReady);
        configReplaced();
        filmReports(() -> controller.onTimeChanged(5_000, 600_000, 2_400_000));
        assertEquals(600_000, state.getHistory().getPosition());
        assertEquals(KEY + "@@@" + ID + "@@@0", state.getHistory().getKey());
        assertEquals("the page and its history go by one key", state.getHistory().getKey(), screen.getHistoryKey());
    }

    /** What was fetched ahead before the change plays; what comes after it is not asked of another configuration. */
    @Test
    public void theNextEpisodeFetchedAheadStillPlaysAfterTheReplacement() {
        saved("线路一", "第5集");
        preloading = true;
        open(line("线路一", 24));
        addressArrives();
        assertEquals("线路一/6", preloads.get(0).getId());
        controller.onPreloadResult(new PlaybackResult<>(preloads.get(0), naming("线路一")));
        filmReports(controller::playbackReady);
        configReplaced();
        filmReports(controller::playbackEnded);
        assertEquals("线路一/6", state.getPlayingRequest().getId());
        assertTrue(errors.isEmpty());
        assertEquals("nothing more is fetched ahead", 1, preloads.size());
        filmReports(controller::playbackReady);
        filmReports(controller::playbackEnded);
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED), errors);
        assertEquals(1, requests.size());
    }

    /** A plugin still running has the detail refreshed: the film stays this page's, no other configuration's source is asked. */
    @Test
    public void aRefreshFromOutsideDoesNotTakeTheFilmToAnotherConfiguration() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        session = true;
        filmReports(controller::playbackReady);
        configReplaced();
        int asked = details;
        controller.refreshDetail();
        assertEquals(asked, details);
        assertTrue("the film is still this page's", screen.isOwner());
        filmReports(controller::playbackEnded);
        assertEquals(List.of(VodPlaybackController.CONFIG_REPLACED), errors);
    }

    /**
     * Android 10 and later clear the view model, and the state with it, before the page's own onDestroy: the film is still
     * its to stop and to save.
     */
    @Test
    public void thePageBeingClosedStillOwnsItsFilm() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        filmReports(controller::playbackReady);
        configReplaced();
        state.reset();
        assertTrue(screen.isOwner());
    }

    /** A pushed address plays under any configuration. Refreshed under another one, the film is still this page's. */
    @Test
    public void aPushedFilmRefreshedUnderAnotherConfigurationStaysThisPages() {
        key = SiteApi.PUSH;
        saved.setKey(key + "@@@" + ID + "@@@0");
        saved("线路一", "第1集");
        open(line("线路一", 3));
        addressArrives();
        session = true;
        filmReports(controller::playbackReady);
        configReplaced();
        controller.refreshDetail();
        open(line("线路一", 3));
        assertTrue(screen.isOwner());
        filmReports(controller::playbackEnded);
        assertEquals("线路一/2", last().getId());
        // Refreshed as the configuration was being replaced.
        addressArrives();
        filmReports(controller::playbackReady);
        controller.refreshDetail();
        configReplaced();
        open(line("线路一", 3));
        open(line("线路一", 3));
        filmReports(controller::playbackEnded);
        assertEquals("线路一/3", last().getId());
    }

    /** With nothing on screen yet there is no film to keep: the title is of the configuration that answers. */
    @Test
    public void aTitleAskedForAgainBeforeItHadLinesIsOfTheConfigurationInUse() {
        configReplaced();
        controller.refreshDetail();
        assertEquals(numberOf("配置二"), controller.getConfigId());
    }

    /** From its detail on, a source opened under the new configuration is of that one. */
    @Test
    public void aSourceOpenedAfterTheReplacementIsOfTheConfigurationInUse() {
        saved("线路一", "第5集");
        open(line("线路一", 24));
        addressArrives();
        configLoads("配置二");
        assertEquals(0, controller.getConfigId());
        pickSource("other");
        assertEquals("before its detail is asked for", numberOf("配置二"), controller.getConfigId());
        configIsThere();
        assertEquals(numberOf("配置二"), controller.getConfigId());
        open(line("线路A", 24));
        addressArrives();
        filmReports(controller::playbackReady);
        filmReports(controller::playbackEnded);
        assertEquals("线路A/6", last().getId());
        assertTrue(errors.isEmpty());
    }

    /** Another title opened on the same page starts over. */
    @Test
    public void aPageWithoutADetailGoesByTheConfigurationInUse() {
        configReplaced();
        controller.reset();
        assertEquals(numberOf("配置二"), controller.getConfigId());
        controller.checkId();
        assertEquals(numberOf("配置二"), controller.getConfigId());
        configLoads("配置三");
        assertEquals("asked under the one before", numberOf("配置二"), controller.getConfigId());
    }

    /** Each quality is an address of its own, which knows nothing of the danmaku found for the one before. */
    @Test
    public void anotherQualityAsksForTheEpisodesDanmakuAgain() {
        saved("线路一", "第2集");
        open(line("线路一", 3));
        addressArrives();
        assertEquals(List.of("第2集"), danmaku);
        Result other = new Result();
        other.setUrl("http://127.0.0.1/other");
        controller.selectQuality(other);
        assertEquals(List.of("第2集", "第2集"), danmaku);
    }

    /** The list of 换弹幕 may be open: it hears of the next episode when that is asked for, not when it plays. */
    @Test
    public void theDanmakuOfTheEpisodeBeforeIsLeftWhenTheNextAddressIsAskedFor() {
        saved("线路一", "第2集");
        open(line("线路一", 3));
        addressArrives();
        controller.nextEpisode(true);
        assertEquals(List.of("第2集", "第3集"), danmakuAwaited);
        assertEquals(List.of("第2集"), danmaku);
        addressArrives();
        assertEquals(List.of("第2集", "第3集"), danmaku);
    }

    private final class SavedHistory extends VodHistoryPolicy {
        // The first source's history is the saved one; another source has its own (stale, or none yet).
        @Override public History findOrCreate(String key, int cid, String mark, Vod item) {
            if (key.equals(saved.getKey()) && !mergedAway) return saved;
            return stored.computeIfAbsent(key, k -> {
                History history = new History();
                history.setKey(k);
                history.setPosition(C.TIME_UNSET);
                history.setDuration(C.TIME_UNSET);
                history.findEpisode(new ArrayList<>());
                if (mergedAway) {
                    // A new row starts on the first line's first episode.
                    history.setVodFlag(item.getFlags().get(0).getFlag());
                    history.setVodRemarks(item.getFlags().get(0).getEpisodes().get(0).getName());
                }
                return history;
            });
        }
        // As the database has it: this source's own row, else the title's newest.
        @Override public String wanted(String key, int cid, String mark, String name) {
            if (key.equals(saved.getKey()) && !mergedAway) return saved.getVodRemarks();
            if (stored.containsKey(key)) return stored.get(key).getVodRemarks();
            return stored.values().stream().findFirst().map(History::getVodRemarks).orElse("");
        }
        @Override public boolean isDrama(int cid, String site) { return false; }
        @Override public List<String> dramasOf(String key, int cid, String name) { return List.of(); }
        @Override public History leftWith(String key, int cid, String name) { return null; }
        @Override public void save(History history) {}
        @Override public void save(History history, boolean exit) {}
        @Override public void saveCurrent(History history) {}
        @Override public void saveProgress(History history, boolean exit, long time, long position, long duration) { if (position > 0) history.setPosition(position); }
    }

    // What the page was told to draw of a title, in order.
    private final List<String> drawn = new ArrayList<>();
    private boolean qualities;
    private long playerPosition;

    private final class Screen implements VodPlaybackHost {
        @Override public String getVodKey() { return key; }
        @Override public String getVodId() { return ID; }
        @Override public void setVodId(String id) {}
        @Override public void renderUnopened(History history) { drawn.add("unopened"); }
        @Override public String getVodName() { return "QA"; }
        @Override public String getVodPic() { return ""; }
        @Override public String getVodMark() { return ""; }
        // As both screens make it, and what the player's film is known by from its start.
        private String filmKey;
        boolean isOwner() { return getHistoryKey().equals(filmKey); }
        @Override public String getHistoryKey() { return key + "@@@" + ID + "@@@" + controller.getConfigId(); }
        @Override public boolean isSiteChangeable() { return changeable; }
        @Override public boolean isFromCollect() { return fromCollect; }
        @Override public boolean isHostFinishing() { return false; }
        @Override public boolean isPlayerEmpty() { return false; }
        @Override public boolean hasPlaybackSession() { return session; }
        @Override public boolean isFullscreenForPlayback() { return false; }
        @Override public boolean isLivePlayback() { return false; }
        @Override public boolean canTrackPlaybackProgress() { return playerPosition > 0; }
        @Override public boolean canPreloadNext() { return preloading; }
        @Override public void onPlaybackRetry(boolean quiet) { retried++; if (quiet) quietRetries++; }
        @Override public long getPlayerPosition() { return playerPosition; }
        @Override public long getPlayerDuration() { return 0; }
        @Override public void usePushId(String id) {}
        @Override public void onPlaybackRequested() { spinners++; }
        @Override public void prepareSource(Vod item) { key = item.getSiteKey(); }
        @Override public void stopPlaybackForRefresh() { stops++; }
        @Override public void renderSeasons(List<Integer> numbers, int open) { seasonRow = numbers; }
        @Override public void resetPlaybackForError(String msg) { errors.add(msg); }
        @Override public void replay(long position) {}
        @Override public void startPlayback(Result result, boolean useParse, long startPositionMs, MediaMetadata metadata) { filmKey = getHistoryKey(); }
        @Override public boolean preloadPlayback(Result result, long startPositionMs, MediaMetadata metadata) { return preloading; }
        @Override public void clearPreload() {}
        @Override public void awaitDanmaku(History history, Episode episode) { danmakuAwaited.add(episode.getName() + (controller.isAddressAwaited() ? "" : " not awaited")); }
        @Override public void loadDanmaku(Result result, History history, Episode episode) { danmaku.add(episode.getName()); }
        @Override public void renderDetail(Vod item, History history) { drawn.add("detail"); }
        @Override public void renderVodUpdate(Vod item) {}
        @Override public void renderEmptyDetail() {}
        @Override public void renderFallbackName(String name) {}
        @Override public void renderFlags(List<Flag> items) {}
        @Override public void renderEpisodes(List<Episode> items) {}
        // The TV's line row repeats this change as a selection of its own; the screen leaves that alone.
        @Override public void renderFlagSelection(Flag item) {}
        @Override public void renderEpisodeSelection(Episode item) {}
        @Override public void renderReverseEpisodes(List<Episode> items, boolean scroll) {}
        @Override public void renderQuality(Result result, boolean visible) {}
        @Override public void renderQualityVisible(boolean visible) { qualities = visible; }
        @Override public void renderSources(List<Vod> items) { drawnSources.add(items.size()); }
        @Override public void renderHistory(History history) {}
        @Override public void renderUseParse(boolean useParse) {}
        @Override public void renderArtwork(String url) {}
        @Override public void renderDescription(String desc) {}
        @Override public void renderPlaybackMetadata(MediaMetadata metadata) {}
        @Override public void onDetailFallbackScheduled() {}
        @Override public void onDetailFallbackCancelled() { cancelled++; }
        @Override public void onSearchStarted(String keyword) {}
        @Override public void onSearchResult() {}
        @Override public void showDetailMessage(String msg) { if (msg != null && !msg.isEmpty()) notices.add(msg); }
        @Override public void showSwitchLine(Flag flag, String reason) { switched.add(flag.getFlag()); switchReasons.add(reason); }
        @Override public void showSwitchSource(Vod item, String reason) { switchReasons.add(reason); }
        @Override public void showNoNext(boolean reversed) {}
        @Override public void showNoPrev(boolean reversed) {}
        @Override public void schedule(Runnable action, long ms) { scheduled = action; scheduledMs = ms; }
        @Override public void unschedule(Runnable action) { if (scheduled == action) scheduled = null; }
        @Override public void finishVod(String reason) { finished++; reasons.add(reason); }
    }
}
