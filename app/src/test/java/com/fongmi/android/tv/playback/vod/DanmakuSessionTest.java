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
    private int missing;
    private PlaySpec spec;

    private final DanmakuSession session = new DanmakuSession(new DanmakuSession.Search() {
        @Override
        public boolean ready() {
            return api;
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
    public void aFilmWithoutATitleStillPlays() {
        plays(null, "正片");
        session.open(() -> {});
        answers(last(), item("某片", "found"));
        assertEquals("found", onScreen());
        session.restore();
        assertEquals("found", onScreen());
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
}
