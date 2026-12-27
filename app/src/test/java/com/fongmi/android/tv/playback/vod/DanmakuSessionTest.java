package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.player.media.PlaySpec;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Who may replace the danmaku on screen, and what goes along to the next address (#103). Each test plays a title of its own. */
public class DanmakuSessionTest {

    private static final class Asked {
        private final String word;
        private final String episode;
        private final Function<List<Danmaku>, Danmaku> found;
        private final Runnable failed;
        private boolean stopped;

        private Asked(String word, String episode, Function<List<Danmaku>, Danmaku> found, Runnable failed) {
            this.word = word;
            this.episode = episode;
            this.found = found;
            this.failed = failed;
        }
    }

    private final List<Asked> asked = new ArrayList<>();
    private final List<String> shown = new ArrayList<>();
    private boolean api = true;
    private boolean on = true;
    private int missing;
    private PlaySpec spec;

    private final DanmakuSession session = new DanmakuSession(new DanmakuSession.Search() {
        @Override
        public boolean ready() {
            return api;
        }

        @Override
        public boolean on() {
            return on;
        }

        @Override
        public Runnable start(String word, String episode, Function<List<Danmaku>, Danmaku> found, Runnable failed) {
            Asked question = new Asked(word, episode, found, failed);
            asked.add(question);
            return () -> question.stopped = true;
        }
    }, (changed, anew) -> shown.add((anew ? "anew " : "") + onScreen(changed)));

    private static String onScreen(PlaySpec spec) {
        return spec.getSelectedDanmaku() == null ? "-" : spec.getSelectedDanmaku().getUrl();
    }

    private String onScreen() {
        return onScreen(spec);
    }

    /** An address arrives, with danmaku of the source's own or without; searched at once when it has none, as on the TV. */
    private void plays(String title, String episode, String... own) {
        plays(title, episode, own.length == 0, own);
    }

    private void plays(String title, String episode, boolean automatic, String... own) {
        spec = PlaySpec.from("key", "http://127.0.0.1/video", Map.of(), null);
        for (String url : own) spec.addDanmaku(Danmaku.from(null, url));
        session.load(spec, title, episode, true, automatic, own.length > 0);
    }

    private static Danmaku item(String name, String url) {
        return Danmaku.from(name, url);
    }

    private Asked last() {
        return asked.get(asked.size() - 1);
    }

    /** As DanmakuApi: nothing comes from a search that was stopped. */
    private void answers(Asked question, Danmaku... items) {
        if (!question.stopped) question.found.apply(List.of(items));
    }

    private void fails(Asked question) {
        if (!question.stopped) question.failed.run();
    }

    /** What the player does when the danmaku on screen turns out empty. */
    private boolean empty() {
        return spec.replaceEmptyDanmaku() || session.searchInstead(() -> missing++);
    }

    private static Danmaku pushed(String url) {
        return Danmaku.from(url).origin(Danmaku.PUSH);
    }

    @Test
    public void nothingThatArrivesByItselfReplacesTheUsersPick() {
        plays("手选不被顶掉", "第5集");
        Asked search = last();
        session.open(() -> {});
        answers(search, item("手选不被顶掉 第5集", "right"), item("手选不被顶掉之后 第5集", "other"));
        assertEquals("right", onScreen());
        session.pick(session.getResults().get(1));
        assertEquals("other", onScreen());
        assertFalse(session.push(pushed("push"), false));
        assertEquals("other", onScreen());
        assertEquals(1, spec.getDanmakus(Danmaku.PUSH).size());
        // Empty or failed: said, and left to the user.
        assertFalse(empty());
        assertEquals("other", onScreen());
        assertEquals(1, asked.size());
        // Pressed again it is loaded again.
        session.pick(session.getResults().get(1));
        assertEquals("anew other", shown.get(shown.size() - 1));
    }

    @Test
    public void aSearchUnderWayDoesNotReplaceAPickMadeMeanwhile() {
        plays("搜索还没回来", "第5集", true, "own");
        Asked search = last();
        session.pick(spec.getDanmakus().get(0));
        answers(search, item("搜索还没回来 第5集", "found"));
        assertEquals("own", onScreen());
        assertTrue(session.isByHand());
    }

    @Test
    public void aRetryOrAnotherQualityKeepsThePick() {
        plays("同集重试", "第5集");
        answers(last(), item("同集重试 第5集", "right"), item("别的 第5集", "other"));
        session.pick(session.getResults().get(1));
        plays("同集重试", "第5集");
        assertEquals("other", onScreen());
        assertEquals("not searched for again", 1, asked.size());
        // An address that did not come takes nothing away, and the same episode on another line is the same.
        session.load(null, "同集重试", "第5集", true, true, false);
        plays("同集重试[4K]", "05.mkv", "own");
        assertEquals("other", onScreen());
        assertTrue(session.isByHand());
    }

    @Test
    public void theNextEpisodeIsAutomaticAgainWithTheWordsAndTheShowThatWerePicked() {
        plays("下一集跟着", "第5集");
        answers(last(), item("下一集跟着 第5集", "wrong5"));
        assertEquals("wrong5", onScreen());
        session.search("另一个片名");
        answers(last(), item("另一个片名(2024) 第5集", "right5"), item("下一集跟着 第5集", "wrong5"));
        assertEquals("a list changes nothing on screen", "wrong5", onScreen());
        session.pick(session.getResults().get(0));
        plays("下一集跟着", "第6集");
        assertFalse(session.isByHand());
        assertEquals("另一个片名", last().word);
        assertEquals("第6集", last().episode);
        answers(last(), item("下一集跟着 第6集", "wrong6"), item("另一个片名(2024) 第6集", "right6"));
        assertEquals("right6", onScreen());
        // The show has no such episode: not the one that was replaced by hand.
        plays("下一集跟着", "第7集");
        answers(last(), item("下一集跟着 第7集", "wrong7"));
        assertEquals("-", onScreen());
        // Another title goes by its own name.
        plays("下一集跟着 第二季", "第6集");
        assertEquals("下一集跟着 第二季", last().word);
    }

    @Test
    public void automaticAgainForgetsWhatWasPicked() {
        plays("恢复自动", "第5集");
        answers(last(), item("恢复自动 第5集", "right"), item("别的 第5集", "other"));
        session.pick(session.getResults().get(1));
        session.restore();
        assertFalse(session.isByHand());
        assertFalse(session.isFollowing());
        assertEquals("right", onScreen());
        assertEquals("from the list it has", 1, asked.size());
        plays("恢复自动", "第6集");
        assertEquals("恢复自动", last().word);
        answers(last(), item("恢复自动 第6集", "right6"), item("别的 第6集", "other6"));
        assertEquals("right6", onScreen());
    }

    @Test
    public void automaticAgainLeavesTheShowItFollowed() {
        plays("不再跟着", "第5集");
        answers(last(), item("不再跟着 第5集", "right5"));
        session.search("另一部");
        answers(last(), item("另一部 第5集", "other5"));
        session.pick(session.getResults().get(0));
        plays("不再跟着", "第6集");
        answers(last(), item("另一部 第6集", "other6"));
        assertEquals("other6", onScreen());
        assertTrue(session.isFollowing());
        session.restore();
        assertEquals("不再跟着", last().word);
        answers(last(), item("不再跟着 第6集", "right6"));
        assertEquals("right6", onScreen());
        assertEquals("不再跟着", session.getWord());
        assertEquals("right6", session.getResults().get(0).getUrl());
    }

    @Test
    public void automaticAgainGoesBackToTheSourcesOwn() {
        plays("恢复片源", "第5集", "own", "own2");
        session.open(() -> {});
        answers(last(), item("恢复片源 第5集", "found"));
        assertEquals("own", onScreen());
        session.pick(session.getResults().get(0));
        assertEquals("found", onScreen());
        session.restore();
        assertEquals("own", onScreen());
        // The source's own, picked by hand, is for this episode and says nothing about a search.
        session.pick(spec.getDanmakus(Danmaku.SOURCE).get(1));
        assertEquals("own2", onScreen());
        assertFalse(session.isFollowing());
        plays("恢复片源", "第6集", "own6", "own62");
        assertEquals("own6", onScreen());
    }

    @Test
    public void anEmptyOneOfTheSourceIsSearchedForOnceForEachAddress() {
        plays("片源为空", "第5集", "own");
        assertEquals(0, asked.size());
        assertTrue(empty());
        assertEquals(1, asked.size());
        answers(last(), item("片源为空 第4集", "found4"));
        assertEquals(1, missing);
        assertFalse("once", empty());
        assertEquals(1, asked.size());
        // The next address of the same episode has its own turn; so has the next episode.
        plays("片源为空", "第5集", "own");
        assertTrue(empty());
        plays("片源为空", "第6集", "own6");
        assertTrue(empty());
        answers(last(), item("片源为空 第6集", "found6"));
        assertEquals("found6", onScreen());
        // That one empty as well: nothing is left.
        assertFalse(empty());
    }

    @Test
    public void anEmptyOneWhileTheSearchIsUnderWayWaitsForIt() {
        plays("还在搜", "第5集", true, "own");
        assertTrue(empty());
        assertEquals(1, asked.size());
        fails(last());
        assertEquals(1, missing);
        plays("还在搜", "第6集", true, "own6");
        assertTrue(empty());
        answers(last(), item("还在搜 第6集", "found6"));
        assertEquals("found6", onScreen());
        assertEquals(1, missing);
    }

    @Test
    public void withoutAnApiOrTheSourcesLeaveNothingIsSearched() {
        api = false;
        plays("没有接口", "第5集", "own");
        assertFalse(empty());
        session.open(() -> {});
        session.searchNow(() -> missing++);
        assertEquals(1, missing);
        assertEquals(0, asked.size());
        assertFalse(session.isSearching());
    }

    @Test
    public void whatAPluginHandsOverIsShownUnlessTheUserPicked() {
        plays("插件推送", "第5集");
        assertTrue(session.push(pushed("push"), false));
        assertEquals("push", onScreen());
        // The app's search comes later than the plugin's window: it is there to choose, not in its place.
        answers(last(), item("插件推送 第5集", "found"));
        assertEquals("push", onScreen());
        assertTrue(empty());
        assertEquals("found", onScreen());
        // Picked by hand and handed over once more, it is on screen as it was.
        session.pick(spec.getDanmakus(Danmaku.PUSH).get(0));
        assertTrue(session.push(pushed("push"), false));
        assertEquals(1, spec.getDanmakus(Danmaku.PUSH).size());
        // Pushed for this episode, not for the next.
        plays("插件推送", "第6集");
        assertEquals("-", onScreen());
        assertEquals(0, spec.getDanmakus(Danmaku.PUSH).size());
    }

    /** The case of #103: the source's own is the wrong one, at every episode. */
    @Test
    public void theSourcesOwnGivesWayToTheShowThatWasPicked() {
        plays("片源自带错的", "第5集", "own5");
        session.open(() -> {});
        answers(last(), item("另一部 第5集", "right5"));
        assertEquals("a list changes nothing on screen", "own5", onScreen());
        session.pick(session.getResults().get(0));
        session.close();
        plays("片源自带错的", "第6集", "own6");
        assertEquals("until the search has answered", "own6", onScreen());
        answers(last(), item("另一部 第6集", "right6"));
        assertEquals("right6", onScreen());
        // That show has no such episode, or nothing answers: the source's own stays.
        plays("片源自带错的", "第7集", "own7");
        answers(last(), item("片源自带错的 第7集", "other7"));
        assertEquals("own7", onScreen());
        plays("片源自带错的", "第8集", "own8");
        fails(last());
        assertEquals("own8", onScreen());
        // Back to automatic, it is the source's own again, and nothing is searched for.
        session.restore();
        int before = asked.size();
        plays("片源自带错的", "第9集", "own9");
        assertEquals("own9", onScreen());
        assertEquals(before, asked.size());
    }

    /** Some plugins push one at every episode, before the search has answered or after: the show it has wrong is corrected once. */
    @Test
    public void aPluginsOwnPushDoesNotTakeThePlaceOfTheShowThatWasPicked() {
        plays("插件每集都推", "第5集");
        assertTrue(session.push(pushed("push5"), false));
        answers(last(), item("另一部 第5集", "right5"));
        session.pick(session.getResults().get(0));
        plays("插件每集都推", "第6集");
        assertTrue(session.push(pushed("push6"), false));
        assertEquals("push6", onScreen());
        answers(last(), item("另一部 第6集", "right6"));
        assertEquals("right6", onScreen());
        plays("插件每集都推", "第7集");
        answers(last(), item("另一部 第7集", "right7"));
        assertFalse(session.push(pushed("push7"), false));
        assertEquals("right7", onScreen());
        assertEquals("listed", 1, spec.getDanmakus(Danmaku.PUSH).size());
        // One the user chose in the plugin's own window is shown, and stays when the search answers late.
        assertTrue(session.push(pushed("chosen7"), true));
        assertEquals("chosen7", onScreen());
        plays("插件每集都推", "第8集");
        assertTrue(session.push(pushed("chosen8"), true));
        answers(last(), item("另一部 第8集", "right8"));
        assertEquals("chosen8", onScreen());
        // Nor does the plugin's own take its place after a retry.
        plays("插件每集都推", "第8集");
        assertFalse(session.push(pushed("push8"), false));
        assertEquals("chosen8", onScreen());
    }

    @Test
    public void onePushedAgainAfterItFailedIsLoadedAgain() {
        plays("再推一次", "第5集", false);
        session.push(pushed("push"), true);
        assertFalse(spec.replaceEmptyDanmaku());
        assertTrue(session.push(pushed("push"), true));
        assertEquals("anew push", shown.get(shown.size() - 1));
        int before = shown.size();
        assertTrue(session.push(pushed("push"), true));
        assertEquals("not while it is there", before, shown.size());
    }

    @Test
    public void openingTheListAgainAsksAgainAfterAFailure() {
        plays("上次搜索失败", "第5集");
        fails(last());
        session.open(() -> {});
        assertEquals(2, asked.size());
        assertTrue(session.isSearching());
        assertFalse(session.isFailed());
        answers(last(), item("上次搜索失败 第5集", "found"));
        assertEquals(1, session.getResults().size());
        assertEquals("a list changes nothing on screen", "-", onScreen());
    }

    @Test
    public void aFilmWithoutATitleIsAskedForOnlyWithTheUsersWords() {
        plays(null, "正片");
        session.open(() -> {});
        assertFalse(session.isSearching());
        assertEquals(0, asked.size());
        session.search("某片");
        answers(last(), item("某片", "found"));
        session.pick(session.getResults().get(0));
        assertEquals("found", onScreen());
        session.restore();
        assertEquals("-", onScreen());
        assertEquals(1, asked.size());
    }

    /** A pushed link has its address for a title and an episode, token and all. */
    @Test
    public void anAddressIsNeverSearchedFor() {
        String link = "https://media.example/movie.mp4?token=secret";
        plays(link, link);
        session.open(() -> {});
        session.searchNow(() -> missing++);
        assertEquals(1, missing);
        session.search(link);
        session.restore();
        assertFalse(empty());
        assertEquals(0, asked.size());
        assertEquals("nor offered as words", "", session.getWord());
        assertFalse(session.isSearching());
        assertTrue(session.getResults().isEmpty());
        // The user's words are.
        session.search("推送的某片");
        assertEquals("推送的某片", last().word);
        assertEquals("", last().episode);
        answers(last(), item("推送的某片", "found"));
        session.pick(session.getResults().get(0));
        assertEquals("found", onScreen());
        // They are for this link, not for the next.
        plays("https://media.example/other.mp4?token=secret", "正片");
        assertEquals(1, asked.size());
        assertFalse(session.isFollowing());
        assertEquals("-", onScreen());
        // An episode of a title of its own, named by its address.
        plays("有片名的", "content://media/external/video/5");
        assertEquals("有片名的", last().word);
        assertEquals("", last().episode);
    }

    @Test
    public void withDanmakuOffAPickedShowIsNotAskedFor() {
        plays("关了弹幕", "第5集", "own5");
        session.open(() -> {});
        answers(last(), item("另一部 第5集", "right5"));
        session.pick(session.getResults().get(0));
        session.close();
        on = false;
        session.checkSwitch();
        plays("关了弹幕", "第6集", false, "own6");
        assertEquals(1, asked.size());
        // Opening the list is the user's wish.
        session.open(() -> {});
        assertEquals(2, asked.size());
        session.close();
        plays("关了弹幕", "第7集", false, "own7");
        assertEquals(2, asked.size());
        // On again it is followed as if it had been on, also with one of the source's own there.
        on = true;
        session.checkSwitch();
        assertEquals("第7集", last().episode);
        answers(last(), item("另一部 第7集", "right7"));
        assertEquals("right7", onScreen());
        // Once.
        session.checkSwitch();
        assertEquals(3, asked.size());
    }

    @Test
    public void switchingDanmakuOffStopsItsSearchAndOnTakesItUpAgain() {
        plays("搜到一半关掉", "第5集");
        Asked first = last();
        on = false;
        session.checkSwitch();
        assertTrue(first.stopped);
        assertFalse(session.isSearching());
        on = true;
        session.checkSwitch();
        assertEquals(2, asked.size());
        // The press that switched it on asks for no second one, and hears of its end.
        session.searchNow(() -> missing++);
        assertEquals(2, asked.size());
        fails(last());
        assertEquals(1, missing);
        // One that had answered is not asked again, and neither is anything for a pick.
        on = false;
        session.checkSwitch();
        on = true;
        session.checkSwitch();
        assertEquals(2, asked.size());
        plays("搜到一半关掉", "第6集");
        session.push(pushed("push6"), false);
        session.pick(spec.getDanmakus().get(0));
        on = false;
        session.checkSwitch();
        on = true;
        session.checkSwitch();
        assertEquals(3, asked.size());
    }

    /** Remakes under one title: what was picked for one says nothing about the other. */
    @Test
    public void aTitleOfAnotherYearDoesNotFollow() {
        plays("翻拍剧(1995)", "第5集", "own");
        session.open(() -> {});
        session.search("翻拍剧 老版");
        answers(last(), item("翻拍剧(1995) 第5集", "old5"));
        session.pick(session.getResults().get(0));
        session.close();
        plays("翻拍剧(2006)", "第6集", "own6");
        assertFalse(session.isFollowing());
        assertEquals("own6", onScreen());
        session.open(() -> {});
        session.search("翻拍剧 新版");
        answers(last(), item("翻拍剧(2006) 第6集", "new6"));
        session.pick(session.getResults().get(0));
        session.restore();
        session.close();
        // Nor is it overwritten, or taken away with the other's.
        plays("翻拍剧(1995)", "第6集", "own6");
        assertTrue(session.isFollowing());
        assertEquals("翻拍剧 老版", last().word);
    }

    @Test
    public void aPickIsFollowedWhateverCharactersTheTitleIsIn() {
        plays("繁體劇", "第5集");
        answers(last(), item("繁體劇 第5集", "wrong5"), item("另一部戲 第5集", "right5"));
        session.pick(session.getResults().get(1));
        plays("繁体剧", "第6集");
        assertTrue(session.isFollowing());
        answers(last(), item("繁体剧 第6集", "wrong6"), item("另一部戏 第6集", "right6"));
        assertEquals("right6", onScreen());
    }

    /** The first season often goes unnamed, on one line and not on the other. */
    @Test
    public void anotherLineThatNamesTheFirstSeasonKeepsThePick() {
        plays("换线路", "第05集", "own");
        session.push(pushed("push"), false);
        session.pick(spec.getDanmakus(Danmaku.PUSH).get(0));
        plays("换线路", "S01E05.mkv", "own");
        assertTrue(session.isByHand());
        assertEquals("push", onScreen());
    }

    @Test
    public void anotherFilmOfACollectionIsNotTheSameForItsNumber() {
        plays("电影合集", "战狼2", "own");
        session.pick(spec.getDanmakus().get(0));
        plays("电影合集", "流浪地球2", "own2");
        assertFalse(session.isByHand());
        assertEquals("own2", onScreen());
    }

    /** Nor is what the search found for the one picked for the next: a film has no next episode. */
    @Test
    public void aFilmPickedInACollectionIsNotFollowedToTheNextOne() {
        plays("另一合集", "战狼2");
        session.open(() -> {});
        session.search("战狼2");
        answers(last(), item("战狼2(2017) - 正片", "wolf"), item("战狼(2015) - 正片", "wolf1"));
        session.pick(session.getResults().get(0));
        session.close();
        for (String next : new String[]{"流浪地球2", "流浪地球", "战狼3.mkv"}) {
            plays("另一合集", next, "own");
            answers(last(), item("战狼2(2017) - 正片", "wolf"), item("战狼(2015) - 正片", "wolf1"));
            assertEquals(next, "own", onScreen());
        }
        // Back at the film it was picked for, and on lines that name it otherwise.
        for (String same : new String[]{"战狼2 4K.mkv", "战狼2 加长版.mkv", "Wolf.Warrior.2.2017.1080p.mkv", "正片"}) {
            plays("另一合集", same, "own");
            answers(last(), item("战狼2(2017) - 正片", "wolf"));
            assertEquals(same, "wolf", onScreen());
        }
    }

    /** A service that answers without saying which episode: it was asked for this one, and is believed. */
    @Test
    public void aPickedShowWhoseNamesSayNoEpisodeIsFollowed() {
        plays("名字里没有集号", "第5集", "own5");
        session.open(() -> {});
        answers(last(), item("另一部", "right5"));
        session.pick(session.getResults().get(0));
        session.close();
        plays("名字里没有集号", "第6集", "own6");
        answers(last(), item("另一部", "right6"));
        assertEquals("right6", onScreen());
        plays("名字里没有集号", "第7集", "own7");
        answers(last(), item("另一部", "right5"));
        assertEquals("right5", onScreen());
    }

    @Test
    public void whileTheNextAddressIsAwaitedNothingOfTheEpisodeBeforeIsLeft() {
        int[] drawn = {0};
        plays("等下一集", "第5集", "own5");
        PlaySpec fifth = spec;
        session.open(() -> drawn[0]++);
        Asked list = last();
        answers(list, item("等下一集 第5集", "found5"));
        Danmaku row = session.getResults().get(0);
        session.search("别的词");
        list = last();
        int before = drawn[0], questions = asked.size();
        session.await("等下一集", "第6集");
        assertTrue(drawn[0] > before);
        assertNull(session.getSpec());
        assertTrue(session.getResults().isEmpty());
        assertTrue(list.stopped);
        assertFalse(session.isSearching());
        // A row pressed in that moment, words entered, a late push: none of it is for the next episode.
        session.pick(row);
        session.search("别的词");
        session.restore();
        assertFalse(session.push(pushed("push5"), true));
        assertEquals("own5", onScreen(fifth));
        assertFalse(session.isFollowing());
        assertEquals(questions, asked.size());
        plays("等下一集", "第6集", "own6");
        assertFalse(session.isByHand());
        assertEquals("own6", onScreen());
        assertEquals("the window stayed open", "第6集", last().episode);
        assertTrue(session.isSearching());
    }

    @Test
    public void aRetryKeepsAllThereIsWhileItsAddressIsAwaited() {
        plays("等同一集", "第5集");
        Asked search = last();
        session.open(() -> {});
        session.await("等同一集", "第5集");
        assertFalse(search.stopped);
        answers(search, item("等同一集 第5集", "found5"), item("别的 第5集", "other5"));
        session.await("等同一集[4K]", "05.mkv");
        assertEquals(2, session.getResults().size());
        session.pick(session.getResults().get(1));
        plays("等同一集[4K]", "05.mkv");
        assertEquals("other5", onScreen());
        assertEquals(1, asked.size());
    }

    /** First in the list stands what automatic takes: of the show that is followed, whatever the title says. */
    @Test
    public void theListBeginsWithTheOneAutomaticTakes() {
        plays("列表顺序", "第5集");
        answers(last(), item("列表顺序 第5集", "own5"), item("另一部 第5集", "other5"));
        assertEquals("own5", session.getResults().get(0).getUrl());
        session.pick(session.getResults().get(1));
        plays("列表顺序", "第6集");
        answers(last(), item("列表顺序 第5集", "own5"), item("列表顺序 第6集", "own6"), item("另一部 第6集", "other6"));
        assertEquals("other6", onScreen());
        assertEquals(List.of("other6", "own6", "own5"), session.getResults().stream().map(Danmaku::getUrl).toList());
        // By its title again.
        session.restore();
        assertEquals("own6", onScreen());
        assertEquals(List.of("own6", "other6", "own5"), session.getResults().stream().map(Danmaku::getUrl).toList());
    }

    @Test
    public void openingTheListChangesNothingOnScreen() {
        plays("打开窗口", "第5集", "own");
        assertTrue(session.push(pushed("push"), false));
        int before = shown.size();
        session.open(() -> {});
        assertTrue(session.isSearching());
        answers(last(), item("打开窗口 第5集", "found"));
        assertEquals("push", onScreen());
        assertEquals(before, shown.size());
        assertEquals(1, session.getResults().size());
        // Open once more: what it has is there.
        session.close();
        session.open(() -> {});
        assertEquals(1, asked.size());
        // The next episode is listed while the window stays open.
        plays("打开窗口", "第6集", "own6");
        assertEquals("第6集", last().episode);
        assertTrue(session.getResults().isEmpty());
    }

    @Test
    public void theListAndTheAutomaticSearchDoNotStopEachOther() {
        plays("各搜各的", "第5集");
        Asked automatic = last();
        session.open(() -> {});
        assertEquals("the list waits for the search under way", 1, asked.size());
        session.search("别的词");
        assertFalse(automatic.stopped);
        Asked list = last();
        answers(automatic, item("各搜各的 第5集", "found"));
        assertEquals("found", onScreen());
        assertTrue("still waiting for its own words", session.isSearching());
        assertTrue(session.getResults().isEmpty());
        fails(list);
        assertTrue(session.isFailed());
        assertEquals("别的词", session.getWord());
        // The same words again after a failure.
        session.search("别的词");
        assertFalse(session.isFailed());
        answers(last());
        assertTrue(session.getResults().isEmpty());
        assertFalse(session.isFailed());
    }

    @Test
    public void anAnswerForTheEpisodeBeforeIsNotForThisOne() {
        plays("旧回答", "第5集");
        Asked fifth = last();
        session.open(() -> {});
        session.search("别的词");
        Asked list = last();
        plays("旧回答", "第6集");
        assertTrue(fifth.stopped);
        assertTrue(list.stopped);
        assertEquals("旧回答", session.getWord());
        assertNull(spec.getSelectedDanmaku());
        // Also when the next one has its own and is not searched for.
        Asked sixth = last();
        plays("旧回答", "第7集", "own7");
        assertTrue(sixth.stopped);
    }

    @Test
    public void switchingDanmakuOnSearchesThisEpisodeAndSaysWhenThereIsNone() {
        plays("打开开关", "第5集", false);
        assertEquals(0, asked.size());
        session.searchNow(() -> missing++);
        answers(last(), item("打开开关 第4集", "found4"));
        assertEquals(1, missing);
        assertEquals("-", onScreen());
        session.release();
        assertFalse(session.isSearching());
    }

    /** The player has nothing to play then, and used to keep the switch to itself. */
    @Test
    public void switchingOffWhileARetryIsAwaitedStopsTheSearch() {
        plays("等地址时关掉", "第5集");
        Asked search = last();
        session.await("等地址时关掉", "第5集");
        on = false;
        session.checkSwitch();
        assertTrue(search.stopped);
        plays("等地址时关掉", "第5集", false);
        assertEquals(1, asked.size());
        assertEquals("-", onScreen());
    }

    @Test
    public void aNewSeasonIsNotTheOneThatWasPicked() {
        plays("新一季", "S01E05.mkv", "own5");
        session.open(() -> {});
        answers(last(), item("另一部 第5集", "right5"));
        session.pick(session.getResults().get(0));
        session.close();
        plays("新一季", "S02E06.mkv", "own6");
        answers(last(), item("另一部 第一季 第6集", "first6"));
        assertEquals("own6", onScreen());
        plays("新一季", "S01E06.mkv", "own6");
        answers(last(), item("另一部 第一季 第6集", "first6"));
        assertEquals("first6", onScreen());
        // The season of the title goes along as well: the names of its episodes do not say it.
        plays("新一季 第二季", "第5集", "own5");
        session.open(() -> {});
        answers(last(), item("另一部 第5集", "right5"));
        session.pick(session.getResults().get(0));
        session.close();
        plays("新一季 第二季", "第6集", "own6");
        answers(last(), item("另一部 第一季 第6集", "first6"));
        assertEquals("own6", onScreen());
    }

    /** A service that signs its addresses gives the same film another one each time. */
    @Test
    public void aFilmPickedInACollectionIsNotFollowedUnderANewAddress() {
        plays("签名合集", "战狼2");
        session.open(() -> {});
        session.search("战狼2");
        answers(last(), item("战狼2(2017) - 正片", "wolf?sign=1"));
        session.pick(session.getResults().get(0));
        session.close();
        plays("签名合集", "流浪地球2", "own");
        answers(last(), item("战狼2(2017) - 正片", "wolf?sign=2"));
        assertEquals("own", onScreen());
        plays("签名合集", "战狼2 4K.mkv", "own");
        answers(last(), item("战狼2(2017) - 正片", "wolf?sign=3"));
        assertEquals("wolf?sign=3", onScreen());
    }

    @Test
    public void whatIsShownForOneHalfOfAFilmIsNotForTheOther() {
        plays("两部片(上)", "正片");
        session.open(() -> {});
        answers(last(), item("两部片(下) 正片", "second"), item("两部片(上) 正片", "first"), item("两部片传奇 正片", "other"));
        assertEquals("first", onScreen());
        session.pick(session.getResults().get(0));
        session.close();
        plays("两部片(下)", "正片");
        assertEquals("-", onScreen());
        assertFalse(session.isFollowing());
        answers(last(), item("两部片(上) 正片", "first"), item("两部片(下) 正片", "second"));
        assertEquals("second", onScreen());
        plays("两部片(上)", "HD", "own");
        answers(last(), item("两部片(下) 正片", "second"), item("两部片(上) 正片", "first"));
        assertEquals("first", onScreen());
    }

    /** On again before the address of a retry has come: searched at once, and what is found goes along to that address. */
    @Test
    public void offAndOnWhileARetryIsAwaited() {
        plays("关了又开", "第5集");
        Asked first = last();
        session.await("关了又开", "第5集");
        on = false;
        session.checkSwitch();
        on = true;
        session.checkSwitch();
        assertTrue(first.stopped);
        assertEquals(2, asked.size());
        answers(last(), item("关了又开 第5集", "right"));
        plays("关了又开", "第5集");
        assertEquals("right", onScreen());
        assertEquals(2, asked.size());
        // The next episode's: nothing is asked before it is there.
        session.await("关了又开", "第6集");
        on = false;
        session.checkSwitch();
        on = true;
        session.checkSwitch();
        assertEquals(2, asked.size());
        plays("关了又开", "第6集");
        assertEquals("第6集", last().episode);
        assertEquals(3, asked.size());
    }

    @Test
    public void whatTheSourceHasItselfIsNoRowOfTheSearch() {
        plays("两边都有", "第5集", "both", "own");
        session.open(() -> {});
        answers(last(), item("两边都有 第5集", "both"), item("另一部 第5集", "other"));
        assertEquals(List.of("other"), session.getResults().stream().map(Danmaku::getUrl).toList());
        session.pick(spec.getDanmakus(Danmaku.SOURCE).get(0));
        assertEquals("both", onScreen());
        assertEquals(Danmaku.SOURCE, spec.getSelectedDanmaku().getOrigin());
        assertFalse("the source's own is no show of the search", session.isFollowing());
        // Nor is what a plugin handed over.
        session.push(pushed("other"), false);
        assertTrue(session.getResults().isEmpty());
        assertFalse(session.isFailed());
        plays("两边都有", "第6集", "both6");
        assertEquals("both6", onScreen());
        assertEquals(1, asked.size() - 1);
    }

    @Test
    public void aTitleWithoutAYearFollowsNoneOfSeveral() {
        for (String year : new String[]{"1995", "2006"}) {
            plays("几版都有(" + year + ")", "第5集", "own");
            session.open(() -> {});
            session.search("几版都有 " + year + "版");
            answers(last(), item("几版都有 " + year + "版 第5集", "pick" + year));
            session.pick(session.getResults().get(0));
            session.close();
        }
        plays("几版都有", "第6集", "own");
        assertFalse(session.isFollowing());
        assertEquals("own", onScreen());
        session.restore();
        // Each of them has kept its own.
        for (String year : new String[]{"1995", "2006"}) {
            plays("几版都有(" + year + ")", "第7集", "own");
            assertTrue(year, session.isFollowing());
            assertEquals("几版都有 " + year + "版", last().word);
        }
        // Automatic again for the one, and the other is the only one left.
        session.restore();
        assertFalse(session.isFollowing());
        plays("几版都有(1995)", "第8集", "own");
        assertEquals("几版都有 1995版", last().word);
        plays("几版都有", "第9集", "own");
        assertEquals("几版都有 1995版", last().word);
    }

    @Test
    public void aPickForTheTitleItselfGoesBeforeThoseOfItsYears() {
        for (String title : new String[]{"自己先算(1995)", "自己先算(2006)", "自己先算"}) {
            plays(title, "第5集", "own");
            session.open(() -> {});
            session.search(title + " 选的");
            answers(last(), item(title + " 选的 第5集", "pick"));
            session.pick(session.getResults().get(0));
            session.close();
        }
        for (String title : new String[]{"自己先算(1995)", "自己先算(2006)", "自己先算"}) {
            plays(title, "第6集", "own");
            assertEquals(title + " 选的", last().word);
        }
    }

    /** Two requests with the same words, the list's and automatic's: the later one's failure is nobody's concern. */
    @Test
    public void aFailedSearchTakesNothingAwayThatIsThere() {
        on = false;
        plays("一好一坏", "第5集", false);
        session.open(() -> {});
        Asked list = last();
        on = true;
        session.restore();
        Asked automatic = last();
        answers(automatic, item("一好一坏 第5集", "found"));
        assertEquals("found", onScreen());
        fails(list);
        assertFalse(session.isFailed());
        assertEquals("found", session.getResults().get(0).getUrl());
        assertEquals("found", onScreen());
        // With other words there is nothing else to show, and the failure is said.
        session.search("别的词");
        fails(last());
        assertTrue(session.isFailed());
        assertEquals("found", onScreen());
    }

    /** With 自动搜索 off nothing is searched again: the list is put in order all the same. */
    @Test
    public void automaticAgainPutsTheListInOrder() {
        plays("重新排", "第5集", "own5");
        session.open(() -> {});
        answers(last(), item("重新排 第5集", "right5"), item("另一部 第5集", "other5"));
        session.pick(session.getResults().get(1));
        session.close();
        plays("重新排", "第6集", "own6");
        answers(last(), item("重新排 第6集", "right6"), item("另一部 第6集", "other6"));
        assertEquals("other6", session.getResults().get(0).getUrl());
        session.restore();
        assertEquals("own6", onScreen());
        assertEquals(List.of("right6", "other6"), session.getResults().stream().map(Danmaku::getUrl).toList());
    }
}
