package com.fongmi.android.tv.playback.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Catchup;
import com.fongmi.android.tv.bean.Channel;
import com.fongmi.android.tv.bean.Epg;
import com.fongmi.android.tv.bean.EpgData;
import com.fongmi.android.tv.bean.Group;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.playback.PlaybackResult;
import com.fongmi.android.tv.utils.Formatters;

import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** 上个频道 and the way back from a past programme, through the controller with a stand-in page. */
public class LiveChannelFlowTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final long HOUR = 3_600_000;

    private final List<Group> groups = new ArrayList<>();
    private final List<LivePlayRequest> requests = new ArrayList<>();
    private final LivePlaybackState state = new LivePlaybackState();
    private Group kept;
    private Group news;
    private Group films;
    private Group shown;
    private EpgData marked;
    // What the player says of the stream, and the clock.
    private boolean live = true;
    private long now;

    private final LivePlaybackHost page = (LivePlaybackHost) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{LivePlaybackHost.class}, (proxy, method, args) -> {
        switch (method.getName()) {
            case "getGroupCount": return groups.size();
            case "getGroup": return groups.get((Integer) args[0]);
            case "getGroupPosition": return groups.indexOf(shown);
            case "isPlayerLive": return live;
            case "hasPlaybackSession", "isPlaybackServiceReady": return true;
            case "getPlayerPosition": return 0L;
            case "getZoneId": return ZONE;
            case "elapsedRealtime": return now;
            case "renderGroupSelection": shown = (Group) args[0]; return null;
            case "renderEpgSelection": marked = (EpgData) args[0]; return null;
        }
        return null;
    });

    private final LivePlaybackController controller = new LivePlaybackController(page, requests::add, state);

    @Before
    public void open() {
        kept = group("kept");
        news = group("news", "n1", "n2", "n3");
        films = group("films", "f1", "f2");
        pick(news, 0);
    }

    private Group group(String name, String... channels) {
        Group group = new Group(name);
        for (String channel : channels) group.getChannel().add(channel(channel));
        groups.add(group);
        return group;
    }

    private Channel channel(String name) {
        Channel channel = Channel.create(name);
        channel.getUrls().add("http://test/" + name);
        return channel;
    }

    // As the page does for a channel picked in the list or typed as a number.
    private void pick(Group group, int position) {
        group.setPosition(position);
        controller.selectGroup(group);
        controller.selectChannel(group.current());
    }

    // The stream asked for last answers and begins to play.
    private void plays() {
        LivePlayRequest request = requests.get(requests.size() - 1);
        Result result = new Result();
        result.setUrl(request.getChannel().getCurrent());
        controller.onPlaybackResult(new PlaybackResult<>(request, result));
        controller.playbackReady();
    }

    private String asked() {
        LivePlayRequest request = requests.get(requests.size() - 1);
        return request.getChannel().getGroup().getName() + "/" + request.getChannel().getName();
    }

    private void ends() {
        now += HOUR;
        controller.playbackEnded();
    }

    @Test
    public void noneYet() {
        assertFalse(controller.previousChannel());
        plays();
        assertFalse(controller.previousChannel());
        assertEquals(1, requests.size());
    }

    @Test
    public void backAcrossGroupsAtItsPlace() {
        pick(news, 1);
        plays();
        pick(films, 1);
        plays();
        assertTrue(controller.previousChannel());
        plays();
        assertEquals("news/n2", asked());
        assertEquals(news, shown);
        // Channel down goes on from there.
        controller.nextChannel();
        plays();
        assertEquals("news/n3", asked());
        assertTrue(controller.previousChannel());
        assertEquals("news/n2", asked());
    }

    @Test
    public void onlyWhatPlayedCounts() {
        plays();
        controller.nextChannel();
        controller.nextChannel();
        plays();
        assertTrue(controller.previousChannel());
        assertEquals("news/n1", asked());
    }

    @Test
    public void passedOnByItselfDoesNotCount() {
        plays();
        pick(films, 0);
        plays();
        live = false;
        ends();
        plays();
        assertEquals("films/f2", asked());
        assertTrue(controller.previousChannel());
        assertEquals("news/n1", asked());
    }

    /** It ended, but there is no other to pass on to: the user who leaves it by hand left it himself. */
    @Test
    public void theOnlyChannelThatEndedIsStillGoneBackTo() {
        groups.removeAll(List.of(kept, news));
        films.getChannel().remove(1);
        pick(films, 0);
        plays();
        live = false;
        ends();
        news = group("news", "n1");
        pick(news, 0);
        plays();
        assertTrue(controller.previousChannel());
        assertEquals("films/f1", asked());
    }

    /** A group behind a password was open and is not any more. */
    @Test
    public void aGroupNoLongerOnThePageIsNotGoneBackTo() {
        Group closed = group("closed", "c1", "c2");
        pick(closed, 1);
        plays();
        pick(news, 0);
        plays();
        groups.remove(closed);
        int before = requests.size();
        assertFalse(controller.previousChannel());
        assertEquals(before, requests.size());
        groups.add(closed);
        assertTrue(controller.previousChannel());
        assertEquals("closed/c2", asked());
    }

    /** A group for each provider: the same name is another stream there. */
    @Test
    public void oneNameInTwoGroupsIsTwoChannels() {
        Group other = group("other", "o1");
        Channel twin = Channel.create("n2");
        twin.getUrls().add("http://other/n2");
        other.getChannel().add(twin);
        pick(news, 1);
        plays();
        pick(other, 1);
        plays();
        assertTrue(controller.previousChannel());
        assertEquals("news/n2", asked());
        plays();
        assertTrue(controller.previousChannel());
        assertEquals("other/n2", asked());
        plays();
        // Its favourite taken out, the one with its stream is gone back to, not the first of its name.
        kept.add(twin);
        pick(kept, 0);
        plays();
        pick(films, 0);
        plays();
        kept.getChannel().clear();
        assertTrue(controller.previousChannel());
        assertEquals("other/n2", asked());
    }

    /** A JSON source can list two channels of one name in one group. */
    @Test
    public void oneNameTwiceInAGroupIsAskedForAnew() {
        Channel twin = channel("n1");
        twin.getUrls().set(0, "http://test/twin");
        news.getChannel().add(twin);
        plays();
        pick(news, 3);
        assertEquals("http://test/twin", requests.get(requests.size() - 1).getChannel().getCurrent());
        plays();
        assertTrue(controller.previousChannel());
        assertEquals("http://test/n1", requests.get(requests.size() - 1).getChannel().getCurrent());
    }

    /** Taken out of the favourites, where another channel of its name has come since. */
    @Test
    public void theFavouriteOfTheSameNameIsNotTheOneThatWasWatched() {
        Channel twin = channel("n1");
        twin.getUrls().set(0, "http://test/twin");
        kept.add(news.getChannel().get(0));
        pick(kept, 0);
        plays();
        pick(films, 0);
        plays();
        kept.getChannel().clear();
        kept.add(twin);
        assertTrue(controller.previousChannel());
        assertEquals("news/n1", asked());
    }

    @Test
    public void aFavouriteIsFoundWhereItIsNow() {
        kept.add(news.getChannel().get(0));
        kept.add(films.getChannel().get(0));
        pick(kept, 1);
        plays();
        pick(news, 2);
        plays();
        kept.getChannel().remove(0);
        assertTrue(controller.previousChannel());
        assertEquals("kept/f1", asked());
        assertEquals(0, kept.getPosition());
    }

    @Test
    public void aFavouriteTakenOutIsFoundInItsOwnGroup() {
        kept.add(films.getChannel().get(1));
        pick(kept, 0);
        plays();
        pick(news, 2);
        plays();
        kept.getChannel().clear();
        assertTrue(controller.previousChannel());
        assertEquals("films/f2", asked());
    }

    @Test
    public void forgottenWithTheSource() {
        plays();
        pick(films, 0);
        plays();
        controller.reset();
        pick(news, 1);
        plays();
        assertFalse(controller.previousChannel());
    }

    @Test
    public void aPastProgrammeOnlyIsLeftForLive() {
        catchup("http://test/tvod?s={utc:}");
        plays();
        assertFalse(controller.isWatchingPast());
        assertTrue(controller.selectEpg(programme(0)));
        assertTrue(controller.isWatchingPast());
        plays();
        // The player may well call a recording live.
        assertTrue(controller.isWatchingPast());

        controller.returnToLive();
        assertFalse(requests.get(requests.size() - 1).isCatchup());
        assertEquals("news/n1", asked());
        assertEquals(programme(1), marked);
        assertFalse(controller.isWatchingPast());
        plays();
        assertFalse(controller.isWatchingPast());
    }

    @Test
    public void theProgrammeOnAirAskedForIsNotAPastOne() {
        catchup("http://test/tvod?s={utc:}");
        plays();
        programme(1).setSelected(true);
        assertTrue(controller.selectEpg(programme(1)));
        assertTrue(requests.get(requests.size() - 1).isCatchup());
        assertFalse(controller.isWatchingPast());
    }

    @Test
    public void aChannelWithoutCatchupIsAlwaysLive() {
        catchup("");
        plays();
        assertFalse(controller.selectEpg(programme(0)));
        // The entry still marked after its end reloads the channel, which plays live.
        programme(0).setSelected(true);
        assertTrue(controller.selectEpg(programme(0)));
        assertFalse(controller.isWatchingPast());
    }

    @Test
    public void aPastProgrammeThatDoesNotOpenStillHasTheWayBack() {
        catchup("http://test/tvod?s={utc:}");
        plays();
        controller.selectEpg(programme(0));
        LivePlayRequest request = requests.get(requests.size() - 1);
        controller.onPlaybackResult(new PlaybackResult<>(request, new Result()));
        assertTrue(controller.isWatchingPast());
        controller.nextChannel();
        assertFalse(controller.isWatchingPast());
    }

    // One programme over, one on air, for the channel being watched.
    private void catchup(String source) {
        long time = System.currentTimeMillis();
        Epg epg = Epg.create("n1", LocalDate.now(ZONE).format(Formatters.DATE));
        epg.getList().add(programme("18:00", time - 2 * HOUR, time - HOUR));
        epg.getList().add(programme("19:00", time - HOUR, time + HOUR));
        Channel channel = news.getChannel().get(0);
        channel.setData(epg);
        Catchup catchup = Catchup.create();
        catchup.setSource(source);
        channel.setCatchup(catchup);
    }

    private EpgData programme(int index) {
        return news.getChannel().get(0).getData(ZONE).getList().get(index);
    }

    // Untitled: a title is put together from the app's own strings.
    private EpgData programme(String start, long from, long to) {
        EpgData data = new EpgData();
        data.setStart(start);
        data.setStartTime(from);
        data.setEndTime(to);
        return data;
    }
}
